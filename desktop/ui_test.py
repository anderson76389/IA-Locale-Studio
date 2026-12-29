"""Integration test of compiled desktop server + Chromium, with simulated engines."""
import http.server, threading, json, subprocess, tempfile, time, urllib.request, pathlib, sys
from playwright.sync_api import expect, sync_playwright
import os
import hashlib
import struct

GGUF = struct.pack('<4sIQQ', b'GGUF', 3, 1, 1) + bytes(100)
DIGEST = 'sha256:' + hashlib.sha256(GGUF).hexdigest()

class Engine(http.server.BaseHTTPRequestHandler):
    imported=False
    uploaded=False
    submitted=[]
    resident=True
    memory_releases=[]
    next_part=threading.Event()
    last_part=threading.Event()
    continuation_event=threading.Event()
    continuation_calls=0
    def log_message(self,*args): pass
    def send(self,data):
        self.send_response(200);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(json.dumps(data).encode())
    def do_GET(self):
        if self.path=='/api/tags':
            models=[{'name':'local:1','size':4000000000,'details':{'format':'gguf'}}]
            if Engine.imported:
                models.append({'name':'test-q4:latest','size':len(GGUF),'details':{'format':'gguf'}})
            self.send({'models':models})
        elif self.path=='/system_stats':self.send({'system':{},'devices':[]})
        elif self.path=='/api/ps':self.send({'models':[{'name':'local:1','size':4000000000,'size_vram':3000000000}] if Engine.resident else []})
        elif self.path=='/queue':self.send({'queue_running':[],'queue_pending':[]})
        elif self.path=='/object_info/CheckpointLoaderSimple':
            self.send({'CheckpointLoaderSimple':{'input':{'required':{'ckpt_name':[['fixture.safetensors','unsafe.ckpt','ace_step_v1_3.5b.safetensors']]}}}})
        elif self.path.startswith('/object_info/'):
            node=self.path.rsplit('/',1)[1]
            options={
                'UNETLoader':{'unet_name':[['wan2.1_t2v_1.3B_fp16.safetensors','wrong.safetensors']]},
                'CLIPLoader':{'clip_name':[['umt5_xxl_fp8_e4m3fn_scaled.safetensors']]},
                'VAELoader':{'vae_name':[['wan_2.1_vae.safetensors']]},
                'SaveVideo':{'codec':[['auto','h264']]}
            }
            self.send({node:{'input':{'required':options.get(node,{})}}})
        elif self.path.startswith('/history/'):
            outputs = [{'filename': 'out.' + suffix, 'type': 'output', 'subfolder': ''}
                       for suffix in ('png', 'mp4', 'wav')]
            self.send({'test': {'status': {'completed': True, 'status_str': 'success'},
                                'outputs': {'1': {'files': outputs}}}})
        elif self.path.startswith('/view?'): self.send_response(200);self.end_headers();self.wfile.write(b'test media bytes')
        else:self.send_error(404)
    def do_POST(self):
        raw=self.rfile.read(int(self.headers.get('Content-Length',0)))
        if self.path=='/api/blobs/'+DIGEST:
            assert raw==GGUF
            Engine.uploaded=True
            self.send_response(201);self.end_headers()
            return
        data=json.loads(raw)
        if self.path=='/api/create':
            assert Engine.uploaded and data['model']=='test-q4' and data['files']=={'model.gguf':DIGEST}
            Engine.imported=True
            self.send({'status':'success'})
            return
        if self.path=='/api/chat':
            messages=data.get('messages',[])
            last=messages[-1].get('content','') if messages else ''
            self.send_response(200);self.end_headers()
            if last=='Test flux progressif':
                for part,event in [('é🙂',Engine.next_part),(' <img src=x>',Engine.last_part),(' fin',None)]:
                    self.wfile.write((json.dumps({'message':{'content':part},'done':event is None})+'\n').encode())
                    self.wfile.flush()
                    if event:assert event.wait(timeout=15)
            elif last=='Test reprise interrompue':
                Engine.continuation_calls+=1
                self.wfile.write(b'{"message":{"content":"Debut"},"done":false}\n');self.wfile.flush()
                Engine.continuation_event.wait(timeout=20)
            elif last.startswith('Continue la réponse précédente'):
                assert messages[-2]['content']=='Debut' and messages[-2]['role']=='assistant'
                assert messages[-3]['content']=='Test reprise interrompue'
                Engine.continuation_calls+=1;Engine.continuation_event.set()
                self.wfile.write(b'{"message":{"content":" et suite."},"done":true}\n')
            else:
                self.wfile.write(b'{"message":{"content":"Bonjour test"},"done":true,"eval_count":2,"eval_duration":1000000000}\n')
        elif self.path=='/prompt':
            Engine.submitted.append(data['prompt']);self.send({'prompt_id':'test'})
        elif self.path=='/api/generate' and data.get('prompt')=='' and data.get('keep_alive')==0:
            assert data['model']=='local:1' and data['stream'] is False
            Engine.resident=False;Engine.memory_releases.append('ollama');self.send({'done':True,'done_reason':'unload'})
        elif self.path=='/free':
            assert data=={'unload_models':True,'free_memory':True}
            Engine.memory_releases.append('comfy');self.send_response(200);self.end_headers()
        else:self.send_error(404)
def import_gguf(page):
    page.click('button[data-kind=texte]')
    page.click('#library-open')
    page.click('#gguf-panel summary')
    feedback=page.locator('#gguf-feedback')
    def upload(name,blob):
        page.locator('#gguf-file').set_input_files({'name':name,'mimeType':'application/octet-stream','buffer':blob})
        page.click('#gguf-import')
    upload('bad.gguf',bytes(124))
    expect(feedback).to_contain_text('v2 ou v3')
    upload('part-00002-of-00003.gguf',GGUF)
    expect(feedback).to_contain_text('GGUF complet')
    assert not Engine.uploaded
    upload('Test Q4.gguf',GGUF)
    expect(feedback).to_contain_text('Modèle disponible',timeout=15000)
    expect(page.locator('#models option[value="test-q4:latest"]')).to_have_count(1)
    upload('Test Q4.gguf',GGUF)
    expect(feedback).to_contain_text('existe déjà')
    expect(page.locator('#pc-model-title')).to_contain_text('Ollama · Texte')
    page.fill('#pc-model-filter','test-q4')
    expect(page.locator('#pc-model-list button')).to_have_count(1)
    page.click('#pc-model-list button')
    expect(page.locator('#models')).to_have_value('test-q4:latest')
    page.click('button[data-kind=code]')
    expect(page.locator('#models')).to_have_value('local:1')
    page.click('button[data-kind=image]')
    expect(page.locator('#pc-model-title')).to_contain_text('ComfyUI · Image')
    expect(page.locator('#pc-model-list button')).to_have_count(0)
    expect(page.locator('#gguf-panel')).to_be_hidden()
    page.click('button[data-kind=texte]')
    expect(page.locator('#models')).to_have_value('test-q4:latest')
    page.reload()
    expect(page.locator('#models')).to_have_value('test-q4:latest')
    print('PASS choix du modèle par atelier, sélection persistante et séparation Ollama / ComfyUI')
    print('PASS import GGUF via le navigateur, fichier invalide, partie numérotée, sélection et doublon')

def wait_url(url):
    for _ in range(100):
        try:
            with urllib.request.urlopen(url,timeout=.2):return
        except Exception:time.sleep(.05)
    raise RuntimeError('server not started')
def mobile_browser(browser):
    """Android WebUI assets with an isolated model response and no external network."""
    root = pathlib.Path(__file__).resolve().parents[1] / 'android/app/src/main/assets/webui'
    tab = browser.new_page(viewport={'width':390,'height':844}, has_touch=True)
    errors = []
    tab.on('pageerror', lambda e: errors.append(str(e)))
    status = {'model':'local','workshopModels':{'Texte':'local','Code':'coder.gguf'},'message':'Prêt','busy':False,'webBusy':False}
    generations = []
    def serve(route):
        path = route.request.url.split('/')[-1].split('#')[0]
        if path in ('status','generate','new'):
            assert route.request.headers.get('x-claude-token') == 'a'*64
            if path == 'generate':
                data = route.request.post_data_json
                generations.append(data['prompt'])
                answer = '<img src=x> réponse' if len(generations)==1 else 'Deuxième réponse'
                status.update(kind=data['kind'],prompt=data['prompt'],answer=answer,state='done',id=str(time.monotonic()))
            if path == 'new':
                status.update(id='',state='')
            route.fulfill(json=status)
        elif path in ('','index.html','app.js','style.css'):
            route.fulfill(path=root/(path or 'index.html'))
        else:
            route.abort()
    tab.route('**/*',serve)
    tab.goto('http://localhost/#'+'a'*64)
    expect(tab.locator('#model')).to_have_text('Android · local')
    assert '#' not in tab.url
    tab.click('#preferences summary')
    tab.select_option('#reading','large')
    tab.check('#still')
    tab.keyboard.press('Escape')
    tab.reload()
    expect(tab.locator('html')).to_have_attribute('data-reading','large')
    expect(tab.locator('html')).to_have_attribute('data-still','true')
    expect(tab.locator('#model')).to_have_text('Android · local')
    expect(tab.locator('.welcome-mark')).to_be_visible()
    expect(tab.locator('#send')).to_be_disabled()
    tab.fill('#prompt','Brouillon privé')
    for w,h in [(360,780),(810,780),(780,360),(360,780)]:
        tab.set_viewport_size({'width':w,'height':h})
        expect(tab.locator('#prompt')).to_have_value('Brouillon privé')
        assert tab.evaluate('document.documentElement.scrollWidth<=innerWidth+1')
    tab.click('button[data-kind=Code]')
    expect(tab.locator('#model')).to_have_text('Android · coder.gguf')
    expect(tab.locator('#prompt')).to_have_value('')
    tab.click('button[data-kind=Texte]')
    expect(tab.locator('#model')).to_have_text('Android · local')
    expect(tab.locator('#prompt')).to_have_value('Brouillon privé')
    tab.click('#send')
    expect(tab.locator('#conversation pre')).to_have_text('<img src=x> réponse')
    assert not tab.locator('#conversation img').count()
    tab.get_by_role('button',name='Modifier').click()
    expect(tab.locator('#prompt')).to_have_value('Brouillon privé')
    tab.once('dialog',lambda d:d.accept())
    tab.get_by_role('button',name='Régénérer').click()
    # The first response stays visible while the new conversation is opening.
    expect(tab.locator('#conversation pre')).to_have_text(['Deuxième réponse'])
    assert generations == ['Brouillon privé', 'Brouillon privé']
    for width in (320,390,768,1024,1440):
        tab.set_viewport_size({'width':width,'height':800})
        assert tab.evaluate('document.documentElement.scrollWidth<=innerWidth+1'),width
    tab.evaluate("chats.Texte=Array.from({length:16},(_,i)=>({q:'Test '+i,a:'Résultat '+i})); draw(); messagesArea.scrollTop=0;draw(true)")
    expect(tab.locator('#jump-end')).to_be_visible()
    tab.click('#jump-end')
    expect(tab.locator('#jump-end')).to_be_hidden()
    assert tab.evaluate('atEnd()')
    tab.click('#fresh')
    expect(tab.locator('#welcome')).to_be_visible()
    # Cumulative Android snapshots must preserve the live node, the reading
    # position and a new draft typed while the previous reply is running.
    status.update(id='live',kind='Texte',prompt='Flux',answer='é🙂',state='running',webBusy=True,busy=True)
    tab.evaluate('status()')
    expect(tab.locator('#stop')).to_be_visible()
    expect(tab.locator('#partial')).to_have_text('é🙂')
    live_node=tab.evaluate_handle("document.querySelector('#partial').firstChild")
    status.update(answer='é🙂 <img src=x>'+' ligne\n'*80)
    tab.evaluate('status()')
    assert tab.evaluate("node=>node===document.querySelector('#partial').firstChild",live_node)
    assert not tab.locator('#partial img').count()
    tab.evaluate('messagesArea.scrollTop=20')
    tab.fill('#prompt','Prochaine question')
    status.update(answer=status['answer']+'fin')
    tab.evaluate('status()')
    assert tab.evaluate('messagesArea.scrollTop')<80
    status.update(state='done',webBusy=False,busy=False)
    tab.evaluate('status()')
    expect(tab.locator('#live')).to_be_hidden()
    expect(tab.locator('#turns pre')).to_have_count(1)
    expect(tab.locator('#turns pre')).to_contain_text('fin')
    expect(tab.locator('#prompt')).to_have_value('Prochaine question')
    assert tab.evaluate('messagesArea.scrollTop')<80
    assert not errors,errors
    tab.close()
    print('PASS WebUI Android : session, brouillons, actions, texte non interprété et cinq largeurs')

def run():
    engine=http.server.ThreadingHTTPServer(('127.0.0.1',0),Engine);threading.Thread(target=engine.serve_forever,daemon=True).start()
    base='http://127.0.0.1:'+str(engine.server_port)
    binary = pathlib.Path(sys.argv[1]).resolve(strict=True)
    with tempfile.TemporaryDirectory() as tmp:
        server=subprocess.Popen([str(binary),'-no-browser','-root',tmp,'-port','0','-ollama',base,'-comfy',base],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding="utf-8")
        try:
            line=server.stdout.readline();url=line.split('http://localhost:')[1].strip();url='http://127.0.0.1:'+url;wait_url(url)
            with sync_playwright() as p:
                browser=p.chromium.launch(executable_path=os.environ.get('CHROMIUM_PATH'),args=['--no-sandbox']);page=browser.new_page(accept_downloads=True);errors=[];page.on('pageerror',lambda e:errors.append(str(e)));page.route('**/api/update/check',lambda route:route.fulfill(json={'current':'0.2.40','latest':'0.2.40','available':False,'size':7400000}));page.goto(url);page.locator('#models option[value="local:1"]').wait_for(state='attached')
                mobile_browser(browser)
                page.evaluate('''() => {
                    transcriptFor('texte',Array.from({length:30},(_,i)=>({role:'user',content:'Long message '+i})));
                    controls();feed.scrollTop=25;
                }''')
                expect(page.locator('#jump-end')).to_be_visible()
                page.evaluate('''() => {
                    pending={id:'test-long',prompt:'Question',thread:'history-test'};
                    render({id:'test-long',state:'done',kind:'texte',text:'Réponse',files:[]});
                }''')
                assert page.evaluate('feed.scrollTop')<80
                page.click('#jump-end')
                expect(page.locator('#jump-end')).to_be_hidden()
                assert page.evaluate('atEnd()')
                page.reload()
                page.locator('#models option[value="local:1"]').wait_for(state='attached')
                print('PASS lecture sans saut et retour au dernier message')
                page.set_viewport_size({'width':1366,'height':820})
                expect(page.locator('#shortcuts #clear')).to_be_visible()
                page.click('#fold')
                expect(page.locator('#rail')).to_be_hidden()
                page.reload()
                expect(page.locator('.chat-tools #clear')).to_be_visible()
                page.click('#unfold')
                expect(page.locator('#rail #settings')).to_be_visible()
                page.click('#monitor summary')
                expect(page.locator('#network')).to_be_visible()
                page.keyboard.press('Escape')
                expect(page.locator('#network')).to_be_hidden()
                page.keyboard.press('Control+k')
                expect(page.locator('#thread-search')).to_be_focused()
                page.keyboard.press('Escape')
                page.keyboard.press('Control+,')
                page.select_option('#type-size','large')
                expect(page.locator('html')).to_have_attribute('data-type-size','large')
                page.reload()
                expect(page.locator('html')).to_have_attribute('data-type-size','large')
                page.click('#settings')
                page.select_option('#type-size','normal')
                page.fill('#settings-filter','moteurs performances')
                expect(page.locator('#settings-links button:visible').first).to_contain_text('Moteurs et performances')
                page.fill('#settings-filter','introuvable-12345')
                expect(page.locator('#settings-empty')).to_be_visible()
                page.press('#settings-filter','Escape')
                expect(page.locator('#dialog')).to_be_visible()
                expect(page.locator('#settings-empty')).to_be_hidden()
                page.locator('#settings-links button').first.click()
                expect(page.locator('#dialog .settings-section:focus')).to_have_count(1)
                print('PASS recherche, raccourcis et réinitialisation des réglages')
                page.select_option('#jump-settings',label='Moteurs et performances')
                expect(page.locator('#dialog .settings-section:focus h3').first).to_have_text('Moteurs et performances')
                page.keyboard.press('Escape')
                print('PASS navigation latérale, raccourcis et accès rapide aux réglages')
                expect(page.locator('#update-banner')).to_be_hidden()
                assert page.locator('#update-status-strip').count()==0
                tab_bar = page.get_by_role('navigation', name='Création')
                expect(tab_bar.get_by_role('button', pressed=True)).to_have_text('Texte')
                expect(page.locator('#examples')).to_have_css('display', 'flex')
                expect(page.locator('.welcome-mark')).to_be_visible()
                expect(page.locator('#generate')).to_be_disabled()
                start_y=page.locator('#prompt').bounding_box()['y']
                page.click('#attachments summary')
                expect(page.locator('[data-attach]').first).to_be_visible()
                page.click('#text-settings summary')
                expect(page.locator('[data-attach]').first).to_be_hidden()
                expect(page.locator('#context')).to_be_visible()
                assert abs(page.locator('#prompt').bounding_box()['y']-start_y)<1
                page.keyboard.press('Escape')
                page.locator('#prompt').fill('Brouillon')
                expect(page.locator('#generate')).to_be_enabled()
                page.locator('#examples button').first.click()
                draft = page.locator('#prompt').input_value()
                assert draft.startswith('Brouillon\n')
                tab_bar.get_by_role('button', name='Code').click()
                expect(page.locator('#prompt')).to_have_value('')
                expect(page.locator('#history-title')).to_have_text('Historique · Code')
                tab_bar.get_by_role('button', name='Texte').click()
                expect(page.locator('#prompt')).to_have_value(draft)
                page.locator('#clear').click()
                expect(page.locator('#prompt')).to_have_value('')
                assert 'blur(' in tab_bar.evaluate('(bar) => getComputedStyle(bar).backdropFilter')
                for w,h in [(1440,900),(768,1024),(390,844),(320,720),(667,375)]:
                    page.set_viewport_size({'width':w,'height':h})
                    for k in ['texte','code','image','video','musique']:
                        page.locator('button[data-kind='+k+']').click();assert page.locator('button.selected').get_attribute('data-kind')==k
                        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth+1'),(w,h,k)
                        if k in ('texte','code'):
                            page.click('#text-settings summary')
                            expect(page.locator('#context')).to_be_visible()
                            assert page.evaluate('document.documentElement.scrollWidth <= innerWidth+1'),(w,h,k,'settings')
                            refresh=page.locator('#refresh').bounding_box()
                            assert refresh and refresh['x']+refresh['width']<=w,(w,h,k,refresh)
                            page.keyboard.press('Escape')
                            expect(page.locator('#context')).to_be_hidden()
                        assert page.locator('#media-settings').is_visible()==(k in ['image','video','musique'])
                    page.evaluate('scrollTo(0, document.body.scrollHeight)')
                    bar = tab_bar.bounding_box()
                    assert bar and bar['x'] >= 0 and bar['x'] + bar['width'] <= w + 1
                    if w <= 760:
                        assert abs(h - (bar['y'] + bar['height']) - 8) <= 1
                        footer = page.locator('footer').bounding_box()
                        assert footer and footer['y'] + footer['height'] <= bar['y']
                    else:
                        header = page.locator('header').bounding_box()
                        assert header and bar['y'] >= header['y'] + header['height']
                    code_tab = tab_bar.get_by_role('button', name='Code')
                    code_tab.focus()
                    code_tab.press('Enter')
                    expect(code_tab).to_have_attribute('aria-pressed', 'true')
                    expect(tab_bar.get_by_role('button', pressed=True)).to_have_count(1)
                    assert page.locator('#heading').bounding_box()['y'] >= 0
                    print(f'PASS {w}×{h}: barre visible au scroll, clavier, cinq ateliers, aucun débordement')
                touch = browser.new_page(
                    viewport={'width': 390, 'height': 844}, is_mobile=True, has_touch=True,
                    reduced_motion='reduce',
                )
                touch.route('**/api/update/check',lambda route:route.fulfill(json={'current':'0.2.40','latest':'0.2.40','available':False,'size':7400000}))
                touch.goto(url)
                touch.get_by_role('button', name='Musique').tap()
                expect(touch.get_by_role('heading', name='Créer de la musique')).to_be_visible()
                expect(touch.get_by_role('button', name='Musique')).to_have_attribute('aria-pressed', 'true')
                touch.close()
                print('PASS navigation tactile avec animations réduites')
                # A fixture response is confined to this test browser; no
                # fictitious production release or actual download is created.
                banner=browser.new_page(viewport={'width':390,'height':844})
                banner.route('**/api/update/check',lambda route:route.fulfill(json={'current':'0.2.40','latest':'0.2.999999','available':True,'size':7400000}))
                banner.goto(url)
                expect(banner.locator('#update-banner')).to_be_visible(timeout=15000)
                expect(banner.locator('#banner-detail')).to_contain_text('0.2.999999')
                for w,h in [(320,720),(390,844),(1200,900)]:
                    banner.set_viewport_size({'width':w,'height':h})
                    assert banner.evaluate('document.documentElement.scrollWidth <= innerWidth+1')
                    expect(banner.locator('#banner-action')).to_be_visible()
                banner.locator('#banner-dismiss').click()
                expect(banner.locator('#update-banner')).to_be_hidden()
                banner.reload()
                banner.wait_for_timeout(1200)
                expect(banner.locator('#update-banner')).to_be_hidden()
                banner.locator('#settings').click()
                expect(banner.locator('#update-auto')).to_be_checked()
                banner.locator('#update-auto').uncheck()
                banner.locator('#update-check').click()
                expect(banner.locator('#update-status')).to_contain_text('0.2.999999')
                banner.locator('#close').click()
                expect(banner.locator('#update-banner')).to_be_visible()
                banner.close()
                print('PASS bannière automatique, masquage par version, recherche manuelle et mise en page')

                # Browser-only fixture: test opt-in, cancellation and progress
                # without performing a multi-gigabyte real engine download.
                setup_page=browser.new_page(viewport={'width':390,'height':844})
                setup_state={'accepted':False,'plans':0,'installs':0,'cancelled':0,'job':{}}
                setup_page.route('**/api/update/check',lambda route:route.fulfill(json={'current':'0.2.40','latest':'0.2.40','available':False,'size':7400000}))
                setup_page.route('**/api/status',lambda route:route.fulfill(json={'models':[],'ollama_error':'fixture absent','comfy_error':'fixture absent','root':tmp,'ollama_setup':{'installed':False,'can_start':False,'can_install':True}}))
                def plan_fixture(route):
                    setup_state['plans']+=1
                    assert route.request.post_data_json=={'amd':True}
                    route.fulfill(json={'version':'v0.40.20','total_bytes':2000000000,'fingerprint':'a'*64})
                def install_fixture(route):
                    setup_state['installs']+=1
                    assert route.request.post_data_json=={'amd':True,'fingerprint':'a'*64}
                    setup_state['job']={'id':'fixture-engine','kind':'engine-install','state':'running','text':'Téléchargement de test','progress':'25 %','files':[]}
                    route.fulfill(status=202,json=setup_state['job'])
                def cancel_fixture(route):
                    setup_state['cancelled']+=1
                    setup_state['job']={**setup_state['job'],'state':'stopped','text':'Installation annulée','progress':''}
                    route.fulfill(json={'requested':True})
                setup_page.route('**/api/engine/install/plan',plan_fixture)
                setup_page.route('**/api/engine/install',install_fixture)
                setup_page.route('**/api/job',lambda route:route.fulfill(json=setup_state['job']))
                setup_page.route('**/api/stop',cancel_fixture)
                setup_page.on('dialog',lambda dialog:dialog.accept() if setup_state['accepted'] else dialog.dismiss())
                setup_page.goto(url)
                expect(setup_page.locator('#install-ollama')).to_be_visible()
                assert setup_state['plans']==0 and setup_state['installs']==0
                setup_page.locator('#engine-amd').check()
                # Explicit user choice remains selected if observer refreshes.
                setup_page.locator('#engine-amd').dispatch_event('change')
                setup_page.locator('#install-ollama').click()
                expect(setup_page.locator('#engine-start-feedback')).to_contain_text('Installation annulée')
                assert setup_state['plans']==1 and setup_state['installs']==0
                setup_state['accepted']=True
                setup_page.locator('#install-ollama').click()
                expect(setup_page.locator('#engine-start-feedback')).to_contain_text('25 %')
                expect(setup_page.locator('#cancel-engine-install')).to_be_visible()
                setup_page.locator('#cancel-engine-install').click()
                expect(setup_page.locator('#cancel-engine-install')).to_be_hidden(timeout=12000)
                assert setup_state['plans']==2 and setup_state['installs']==1 and setup_state['cancelled']==1
                setup_page.close()
                print('PASS assistant installation : consentement, option AMD, progression et annulation simulés')

                # ComfyUI engine installation without weights. Network and
                # multi-GB archives are simulated only in the browser fixture.
                comfy_page=browser.new_page(viewport={'width':390,'height':844})
                comfy_state={'accepted':False,'plans':0,'installs':0,'cancelled':0,'job':{},'platform':'windows','dialogs':[]}
                comfy_page.route('**/api/update/check',lambda route:route.fulfill(json={'current':'0.2.40','latest':'0.2.40','available':False,'size':7400000}))
                comfy_page.route('**/api/status',lambda route:route.fulfill(json={'models':[],'ollama_error':'fixture absent','comfy_error':'fixture absent','root':tmp,'comfy_setup':{'can_start':False,'can_install':True,'installs':[]}}))
                def comfy_plan(route):
                    comfy_state['plans']+=1
                    assert route.request.post_data_json=={'gpu':'amd'}
                    if comfy_state['platform']=='linux':
                        route.fulfill(json={'version':'v0.47.0','platform':'linux','commit':'4ff9e8438fef74e5953a852e9ce22b738f0c837a','index':'https://download.pytorch.org/whl/rocm7.2','total_bytes':0,'fingerprint':'b'*64})
                    else:
                        route.fulfill(json={'version':'v0.47.0','platform':'windows','total_bytes':1725322377,'fingerprint':'b'*64})
                def comfy_install(route):
                    comfy_state['installs']+=1
                    assert route.request.post_data_json=={'gpu':'amd','fingerprint':'b'*64}
                    comfy_state['job']={'id':'fixture-comfy','kind':'comfy-install','state':'running','text':'Moteur uniquement','progress':'25 %','files':[]}
                    route.fulfill(status=202,json=comfy_state['job'])
                def comfy_cancel(route):
                    comfy_state['cancelled']+=1
                    comfy_state['job']={**comfy_state['job'],'state':'stopped','text':'Installation annulée','progress':''}
                    route.fulfill(json={'requested':True})
                comfy_page.route('**/api/comfy/install/plan',comfy_plan)
                comfy_page.route('**/api/comfy/install',comfy_install)
                comfy_page.route('**/api/job',lambda route:route.fulfill(json=comfy_state['job']))
                comfy_page.route('**/api/stop',comfy_cancel)
                def comfy_dialog(dialog):
                    comfy_state['dialogs'].append(dialog.message)
                    if comfy_state['accepted']:dialog.accept()
                    else:dialog.dismiss()
                comfy_page.on('dialog',comfy_dialog)
                comfy_page.goto(url)
                comfy_page.locator('button[data-kind=image]').click()
                expect(comfy_page.locator('#comfy-install')).to_be_visible(timeout=15000)
                assert comfy_state['plans']==0 and comfy_state['installs']==0
                comfy_page.locator('#comfy-install-gpu').select_option('amd')
                comfy_page.locator('#comfy-install').click()
                expect(comfy_page.locator('#comfy-feedback')).to_contain_text('Installation annulée')
                assert comfy_state['plans']==1 and comfy_state['installs']==0
                assert '1.73 Go' in comfy_state['dialogs'][-1]
                comfy_state['platform']='linux'
                comfy_page.locator('#comfy-install').click()
                expect(comfy_page.locator('#comfy-feedback')).to_contain_text('Installation annulée')
                assert comfy_state['plans']==2 and comfy_state['installs']==0
                assert 'Taille totale non déterminable' in comfy_state['dialogs'][-1]
                assert 'rocm7.2' in comfy_state['dialogs'][-1]
                assert '0.00 Go' not in comfy_state['dialogs'][-1]
                comfy_state['accepted']=True
                comfy_page.locator('#comfy-install').click()
                expect(comfy_page.locator('#comfy-feedback')).to_contain_text('25 %',timeout=15000)
                expect(comfy_page.locator('#comfy-install-cancel')).to_be_visible()
                comfy_page.locator('#comfy-install-cancel').click()
                expect(comfy_page.locator('#comfy-install-cancel')).to_be_hidden(timeout=12000)
                assert comfy_state['plans']==3 and comfy_state['installs']==1 and comfy_state['cancelled']==1
                comfy_page.close()
                print('PASS ComfyUI : choix AMD, installation volontaire du moteur, progression et annulation simulées')

                page.set_viewport_size({'width':1200,'height':900});page.locator('button[data-kind=texte]').click();page.locator('#prompt').fill('Test');page.locator('#generate').click();expect(page.locator('#state')).to_have_text('Terminé', timeout=10000);assert 'Bonjour test' in page.locator('#result').inner_text();print('PASS chat simulé dans l’interface')
                expect(page.locator('#files')).to_be_hidden()
                page.click('#toggle-files')
                expect(page.locator('#toggle-files')).to_have_attribute('aria-expanded','true')
                with page.expect_download() as d:page.locator('#files button').first.click()
                assert d.value.suggested_filename=='reponse.txt';assert pathlib.Path(d.value.path()).read_text()=='Bonjour test';print('PASS téléchargement natif sans blob mémoire')
                expect(page.locator('#prompt')).to_have_value('')
                expect(page.locator('#transcript .question')).to_contain_text('Test')
                page.locator('#transcript .question').get_by_role('button',name='Modifier').click()
                expect(page.locator('#prompt')).to_have_value('Test')
                page.locator('#prompt').fill('')
                with page.expect_download() as exported_chat:
                    page.locator('#save-chat').click()
                assert 'Bonjour test' in pathlib.Path(exported_chat.value.path()).read_text(encoding='utf-8')
                page.once('dialog',lambda d:d.dismiss())
                page.locator('#retry').click()
                expect(page.locator('#result')).to_have_text('Bonjour test')
                page.evaluate("formatAnswer(document.querySelector('#result'), " + json.dumps("| Nom | Valeur |\n| --- | --- |\n| a | 42 |") + ")")
                expect(page.locator('#result tbody td').last).to_have_text('42')
                print('PASS édition, export, annulation de régénération et tableau Markdown')
                page.locator('#history-open').click()
                expect(page.locator('#outputs summary').first).to_contain_text('Test')
                page.locator('#thread-search').fill('absent-42')
                expect(page.locator('#no-match')).to_be_visible()
                page.locator('#thread-search').fill('test')
                page.locator('#outputs summary').first.click()
                page.get_by_role('button',name='Épingler',exact=True).click()
                expect(page.locator('#outputs .pinned')).to_have_count(1)
                page.get_by_role('button',name='Ouvrir et reprendre').first.click()
                expect(page.locator('#transcript')).to_contain_text('Bonjour test')
                page.locator('button[data-kind=code]').click()
                expect(page.locator('#transcript')).to_be_hidden()
                page.locator('button[data-kind=texte]').click()
                expect(page.locator('#transcript')).to_contain_text('Bonjour test')
                expect(page.locator('#outputs .pinned')).to_have_count(1)
                page.evaluate('''() => {
                    const d = new DataTransfer();
                    d.items.add(new File(['test'], 'test.txt'));
                    document.getElementById('prompt').dispatchEvent(new DragEvent('drop',{bubbles:true,dataTransfer:d}));
                }''')
                expect(page.locator('#attachment-count')).to_have_text('(1)')
                expect(page.locator('#attached')).to_contain_text('test.txt')
                page.locator('#attachment').set_input_files([
                    {'name':name,'mimeType':'text/plain','buffer':b'test'} for name in ['notes.txt','test.txt']
                ])
                page.get_by_role('button',name='Retirer notes.txt').click()
                expect(page.locator('#attached span')).to_have_text('test.txt')
                assert page.eval_on_selector('#attachment','e=>Array.from(e.files,f=>f.name)')==['test.txt']
                page.locator('#remove-files').click()
                expect(page.locator('#attachment-count')).to_be_empty()
                page.evaluate("formatAnswer(document.querySelector('#result'), " + json.dumps("**Titre**\n```js\nconst x = '<img src=x>';\n```") + ")")
                expect(page.locator('#result strong')).to_have_text('Titre')
                expect(page.locator('#result .keyword')).to_have_text('const')
                expect(page.locator('#result img')).to_have_count(0)
                print('PASS recherche, épinglage, conversations isolées, dépôt et rendu de code')
                page.locator('#clear').click()
                page.fill('#prompt','Test flux progressif')
                page.click('#generate')
                expect(page.locator('#result')).to_have_text('é🙂')
                first_node=page.evaluate_handle("document.querySelector('#result').firstChild")
                Engine.next_part.set()
                expect(page.locator('#result')).to_have_text('é🙂 <img src=x>')
                assert page.evaluate("node=>node===document.querySelector('#result').firstChild",first_node)
                expect(page.locator('#result img')).to_have_count(0)
                Engine.last_part.set()
                expect(page.locator('#state')).to_have_text('Terminé')
                expect(page.locator('#result')).to_have_text('é🙂 <img src=x> fin')
                print('PASS flux UTF-8 incrémental sans recréer la réponse ni interpréter son HTML')
                page.click('#clear')
                page.locator('#prompt').fill('Test reprise interrompue')
                page.locator('#generate').click()
                expect(page.locator('#result')).to_contain_text('Debut',timeout=15000)
                expect(page.locator('#tabs button:disabled')).to_have_count(5)
                page.locator('#stop').click()
                expect(page.locator('#continue-response')).to_be_visible(timeout=15000)
                expect(page.locator('#tabs button:disabled')).to_have_count(0)
                # The consent is explicit and the same original model/prompt
                # is used, not whatever is now in the editor.
                page.once('dialog',lambda dialog:dialog.accept())
                page.locator('#continue-response').click()
                expect(page.locator('#state')).to_have_text('Terminé',timeout=15000)
                expect(page.locator('#result')).to_have_text('Debut et suite.')
                expect(page.locator('#continue-response')).to_be_hidden()
                assert Engine.continuation_calls==2
                expect(page.locator('#files')).to_be_hidden()
                page.click('#toggle-files')
                with page.expect_download() as resumed:page.locator('#files button').first.click()
                assert pathlib.Path(resumed.value.path()).read_text()=='Debut et suite.'
                print('PASS continuation texte interrompu avec contexte conservé')

                page.locator('button[data-kind=code]').click()
                page.locator('#code-pad summary').click()
                page.locator('#source-files').set_input_files([
                    {'name': 'demo.py','mimeType':'text/plain','buffer': b'print(42)'},
                    {'name': 'notes.txt','mimeType':'text/plain','buffer': b'Exemple'}
                ])
                expect(page.locator('#source-code')).to_have_value('--- demo.py ---\nprint(42)\n\n--- notes.txt ---\nExemple')
                page.locator('#source-add').click()
                assert 'print(42)' in page.locator('#prompt').input_value()
                with page.expect_download() as exported:
                    page.locator('#source-save').click()
                assert exported.value.suggested_filename=='studio-code.txt'
                page.locator('#source-clear').click()
                page.locator('#code-pad summary').click()
                print('PASS éditeur local et export texte')
                page.locator('#prompt').fill('Écris une fonction de test')
                page.locator('#generate').click()
                expect(page.locator('#result')).to_contain_text('Bonjour test', timeout=10000)
                expect(page.locator('#state')).to_have_text('Terminé', timeout=10000)
                for kind, suffix in [('image', 'png'), ('video', 'mp4'), ('musique', 'wav')]:
                    page.locator(f'button[data-kind={kind}]').click()
                    page.locator('#image-preset-mode').uncheck()
                    page.locator('#workflow').set_input_files({
                        'name': 'workflow.json', 'mimeType': 'application/json',
                        'buffer': b'{"1":{"class_type":"CLIPTextEncode","inputs":{"text":"{{PROMPT}}"}}}',
                    })
                    page.locator('#trusted').check()
                    page.locator('#prompt').fill(f'{kind} test')
                    page.locator('#generate').click()
                    expect(page.locator('#files')).to_contain_text(f'creation-001.{suffix}', timeout=10000)
                    expect(page.locator('#state')).to_have_text('Terminé',timeout=10000)
                    expect(page.locator('#tabs button:disabled')).to_have_count(0)
                    print(f'PASS atelier {kind} avec moteur simulé')
                # Replay a file arriving before the final history write. Keep
                # all workshops unavailable until the terminal job is rendered.
                page.evaluate('''() => {
                    const finished=job;
                    if(finished.kind!=='musique'||!finished.files.length)throw Error('Missing media');
                    render({...finished,state:'running'});
                    const locked=document.querySelectorAll('#tabs button:disabled').length;
                    document.querySelector('#tabs button[data-kind=image]').click();
                    if(locked!==5||kind!=='musique')throw Error('Premature workshop change');
                    render(finished);
                }''')
                page.locator('button[data-kind=image]').click()
                expect(page.locator('button[data-kind=image]')).to_have_attribute('aria-pressed','true')
                page.locator('#image-preset-mode').check()
                expect(page.locator('#image-preset-controls')).to_be_visible()
                print('PASS ouverture Image après enregistrement Musique')
                expect(page.locator('#workflow-file-controls')).to_be_hidden()
                page.locator('#image-checkpoints-refresh').click()
                expect(page.locator('#image-checkpoint option[value="fixture.safetensors"]')).to_have_count(1)
                expect(page.locator('#image-checkpoint option[value="unsafe.ckpt"]')).to_have_count(0)
                expect(page.locator('#image-checkpoint option[value="ace_step_v1_3.5b.safetensors"]')).to_have_count(0)
                page.locator('#image-checkpoint').select_option('fixture.safetensors')
                page.locator('#image-size').select_option('768')
                page.locator('#trusted').check()
                page.locator('#prompt').fill('Landscape test')
                old_count=len(Engine.submitted)
                page.locator('#generate').click()
                expect(page.locator('#files')).to_contain_text('creation-001.png',timeout=15000)
                assert len(Engine.submitted)==old_count+1
                graph=Engine.submitted[-1]
                assert len(graph)==7 and graph['2']['inputs']['text']=='Landscape test'
                assert graph['1']['inputs']['ckpt_name']=='fixture.safetensors' and graph['4']['inputs']['width']==768
                expect(page.locator('#media-preview img')).to_have_count(1)
                print('PASS atelier Image : inventaire du moteur simulé, workflow standard et aperçu')
                page.locator('button[data-kind=video]').click()
                expect(page.locator('#image-preset-controls')).to_be_hidden()
                expect(page.locator('#video-preset-controls')).to_be_visible()
                expect(page.locator('#workflow-file-controls')).to_be_hidden()
                page.locator('#video-detect').click()
                # Wait for the full, bounded engine inventory rather than an
                # arbitrary 5-second DOM deadline; report the real failure.
                expect(page.locator('#video-detect')).to_be_enabled(timeout=25000)
                expect(page.locator('#video-preset-feedback')).to_contain_text('Tous les fichiers attendus sont détectés')
                expect(page.locator('#video-model')).to_have_value('wan2.1_t2v_1.3B_fp16.safetensors')
                expect(page.locator('#video-model option[value="wrong.safetensors"]')).to_have_count(0)
                expect(page.locator('#video-clip')).to_have_value('umt5_xxl_fp8_e4m3fn_scaled.safetensors')
                expect(page.locator('#video-vae')).to_have_value('wan_2.1_vae.safetensors')
                page.locator('#video-size').select_option('832')
                page.locator('#video-seconds').select_option('3')
                page.locator('#trusted').check()
                page.locator('#prompt').fill('Camera moves over a mountain')
                old_count=len(Engine.submitted)
                page.locator('#generate').click()
                expect(page.locator('#files')).to_contain_text('creation-001.mp4',timeout=15000)
                assert len(Engine.submitted)==old_count+1
                graph=Engine.submitted[-1]
                assert len(graph)==11 and graph['5']['inputs']['text']=='Camera moves over a mountain'
                assert graph['7']['inputs']['length']==49 and graph['7']['inputs']['width']==832
                assert graph['11']['inputs']['format']=='mp4' and graph['11']['inputs']['codec']=='auto'
                expect(page.locator('#media-preview video')).to_have_count(1)
                print('PASS atelier Vidéo : modèles Wan détectés, durée, workflow standard et aperçu')
                page.locator('button[data-kind=musique]').click()
                expect(page.locator('#video-preset-controls')).to_be_hidden()
                expect(page.locator('#music-preset-controls')).to_be_visible()
                page.locator('#music-detect').click()
                expect(page.locator('#music-detect')).to_be_enabled(timeout=25000)
                expect(page.locator('#music-preset-feedback')).to_contain_text('Tous les fichiers attendus sont détectés')
                expect(page.locator('#music-model')).to_have_value('ace_step_v1_3.5b.safetensors')
                page.locator('#music-seconds').select_option('20')
                page.locator('#music-lyrics').fill('[verse] Bonjour la montagne')
                page.locator('#trusted').check()
                page.locator('#prompt').fill('French pop, acoustic guitar')
                old_count=len(Engine.submitted)
                page.locator('#generate').click()
                expect(page.locator('#files')).to_contain_text('creation-001.wav',timeout=15000)
                assert len(Engine.submitted)==old_count+1
                graph=Engine.submitted[-1]
                assert len(graph)==10 and graph['2']['inputs']['tags']=='French pop, acoustic guitar'
                assert graph['2']['inputs']['lyrics']=='[verse] Bonjour la montagne' and graph['4']['inputs']['seconds']==20
                expect(page.locator('#media-preview audio')).to_have_count(1)
                page.locator('#image-preset-mode').uncheck()
                expect(page.locator('#music-preset-controls')).to_be_hidden()
                expect(page.locator('#workflow-file-controls')).to_be_visible()
                print('PASS atelier Musique : modèle ACE-Step, durée, paroles, aperçu et mode avancé')
                page.locator('#settings').click()
                # Every settings action, category, toggle and file import
                # has a locally bundled, non-interactive vector pictogram.
                expect(page.locator('#settings svg[data-glyph="settings"]')).to_have_count(1)
                for selector in ['#dialog button','#dialog summary','#dialog .settings-row input[type=checkbox]','#dialog .tool-row input[type=checkbox]','#dialog input[type=file]']:
                    for control in page.locator(selector).all():
                        target=control.locator('xpath=..') if control.evaluate('(e) => e.tagName==="INPUT"') else control
                        assert target.locator('svg.setting-icon').count()==1, (selector,target.inner_text())
                assert page.locator('#dialog .settings-content svg.setting-icon').count()>=40
                symbols=page.evaluate("async () => new DOMParser().parseFromString(await (await fetch('settings-icons.svg')).text(),'image/svg+xml').querySelectorAll('symbol').length")
                assert symbols>=25,symbols
                for w,h in [(1440,900),(768,1024),(390,844),(320,720)]:
                    page.set_viewport_size({'width':w,'height':h})
                    assert page.locator('#dialog').evaluate('(e)=>e.scrollWidth<=e.clientWidth+1'),(w,h)
                page.set_viewport_size({'width':1200,'height':900})
                print('PASS icônes SVG locales de tous les réglages et adaptation 320–1440 px')
                page.on('dialog',lambda d:d.accept())
                page.get_by_text('Mémoire des moteurs',exact=True).click()
                expect(page.locator('#resource-unload')).to_be_disabled()
                assert Engine.memory_releases==[]
                page.locator('#resource-refresh').click()
                expect(page.locator('#resource-inventory')).to_contain_text('local:1')
                expect(page.locator('#resource-inventory')).to_contain_text('VRAM 2.79 Gio')
                expect(page.locator('#resource-model')).to_have_value('local:1')
                page.locator('#resource-unload').click()
                expect(page.locator('#resource-feedback')).to_contain_text('Modèle absent de la liste',timeout=15000)
                expect(page.locator('#resource-inventory')).to_contain_text('aucun modèle local chargé',timeout=15000)
                expect(page.locator('#resource-unload')).to_be_disabled()
                page.locator('#resource-comfy-free').click()
                expect(page.locator('#resource-feedback')).to_contain_text('ComfyUI a accepté',timeout=15000)
                assert Engine.memory_releases==['ollama','comfy']
                print('PASS mémoire des moteurs : inventaire VRAM, déchargement Ollama, libération ComfyUI sans suppression')
                for theme,color in [('light','rgb(248, 247, 251)'),('oled','rgb(0, 0, 0)'),('dark','rgb(18, 20, 23)')]:
                    page.locator('#theme-select').select_option(theme)
                    expect(page.locator('html')).to_have_attribute('data-theme',theme)
                    expect(page.locator('#selected-theme-icon svg')).to_have_attribute('data-glyph',{'light':'sun','oled':'oled','dark':'moon'}[theme])
                    expect(page.locator('#dialog .assistant-category summary svg').first).to_be_visible()
                    assert page.locator('#dialog .assistant-category summary svg').first.evaluate('(s)=>s.getBBox().width>0'),theme
                    if theme!='dark':assert page.evaluate('getComputedStyle(document.body).backgroundColor')==color
                page.locator('#memory-add').click()
                page.locator('#assistant-name').fill('Préférence de test')
                page.locator('#assistant-content').fill('Réponds en français')
                page.locator('#assistant-editor button[type=submit]').click()
                expect(page.locator('#memory-items')).to_contain_text('Réponds en français')
                expect(page.locator('#memory-items .assistant-entry-heading svg')).to_have_attribute('data-glyph','memory')
                expect(page.locator('#memory-items button svg[data-glyph=edit]')).to_have_count(1)
                expect(page.locator('#memory-items button svg[data-glyph=trash]')).to_have_count(1)
                page.locator('#memory-enabled').uncheck()
                expect(page.locator('#memory-enabled')).not_to_be_checked()
                page.locator('#memory-enabled').check()
                page.locator('#close').click()
                page.locator('button[data-kind=texte]').click()
                page.locator('#prompt').fill('/calcul 2+3*4')
                page.locator('#generate').click()
                expect(page.locator('#result')).to_have_text('14',timeout=15000)
                expect(page.locator('#state')).to_have_text('Terminé',timeout=15000)
                page.locator('#settings').click()
                expect(page.locator('#memory-items')).to_contain_text('Préférence de test')
                page.locator('#memory-clear').click()
                expect(page.locator('#memory-items')).to_contain_text('Aucun élément')
                print('PASS thèmes clair/sombre/OLED, mémoire persistante et calculatrice locale')
                page.locator('#backup').click();expect(page.locator('#maintenance')).to_contain_text('Sauvegarde vérifiée', timeout=10000);page.locator('#backup-list option').nth(1).wait_for(state='attached', timeout=10000);page.locator('#backup-list').select_option(index=1);page.locator('#restore').click();expect(page.locator('#maintenance')).to_contain_text('Restauration vérifiée', timeout=10000);print('PASS sauvegarde/restauration via interface')
                page.locator('#close').click()
                import_gguf(page)
                assert not errors,errors;print('PASS aucune erreur JavaScript non interceptée');browser.close()
        finally:server.terminate();server.wait(timeout=5);engine.shutdown()
if __name__=='__main__':run()
