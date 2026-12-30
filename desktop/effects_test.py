"""Every setting is checked by what it changes, not by the page it opens.

The compiled server and a real browser run against a local engine that records
the exact request it receives, so a switch without effect makes the test fail.
"""
import base64, http.server, json, os, pathlib, re, subprocess, sys, tempfile, threading, urllib.request
from playwright.sync_api import expect, sync_playwright

PNG=base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==')

class Engine(http.server.BaseHTTPRequestHandler):
    chats=[]
    hold=threading.Event()
    def log_message(self,*args):pass
    def answer(self,data):
        self.send_response(200);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(json.dumps(data).encode())
    def do_GET(self):
        if self.path=='/api/tags':self.answer({'models':[{'name':'local:1','size':400000000,'details':{'format':'gguf'}}]})
        elif self.path=='/api/ps':self.answer({'models':[]})
        elif self.path=='/api/version':self.answer({'version':'0.6.8'})
        else:self.send_error(404)
    def do_POST(self):
        data=json.loads(self.rfile.read(int(self.headers.get('Content-Length',0))))
        if self.path=='/api/show':return self.answer({'capabilities':['completion','vision']})
        if self.path=='/api/generate':return self.answer({'response':'ok','done':True,'eval_count':20,'eval_duration':1000000000})
        if self.path!='/api/chat':return self.send_error(404)
        Engine.chats.append(data)
        self.send_response(200);self.end_headers()
        if data['messages'][-1]['content']=='Longue réponse':
            self.wfile.write(b'{"message":{"content":"Premier mot"},"done":false}\n');self.wfile.flush()
            Engine.hold.wait(timeout=20);return
        self.wfile.write(b'{"message":{"content":"Bonjour"},"done":true,"eval_count":2,"eval_duration":1000000000}\n')

def launch(binary,root,base):
    server=subprocess.Popen([str(binary),'-no-browser','-root',root,'-port','0','-ollama',base,'-comfy',base],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8')
    line=server.stdout.readline()
    url='http://127.0.0.1:'+line.split('http://localhost:')[1].strip()
    return server,url

def run():
    engine=http.server.ThreadingHTTPServer(('127.0.0.1',0),Engine)
    threading.Thread(target=engine.serve_forever,daemon=True).start()
    base=f'http://127.0.0.1:{engine.server_port}'
    binary=pathlib.Path(sys.argv[1]).resolve(strict=True)
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as root, sync_playwright() as p:
        server,url=launch(binary,root,base)
        browser=p.chromium.launch(executable_path=os.environ.get('CHROMIUM_PATH'),args=['--no-sandbox'])
        try:
            context=browser.new_context(viewport={'width':1200,'height':900})
            context.grant_permissions(['clipboard-read','clipboard-write'])
            page=context.new_page()
            errors=[];checks=[]
            page.on('pageerror',lambda e:errors.append(str(e)))
            page.on('dialog',lambda d:d.accept())
            def update(route):
                checks.append(1);route.fulfill(json={'current':'1.0.0','latest':'1.0.0','available':False,'size':1})
            page.route('**/api/update/check',update)
            page.goto(url)
            page.locator('#models option[value="local:1"]').wait_for(state='attached')

            def settings():
                if not page.locator('#dialog').evaluate('e=>e.open'):page.click('#settings')
            def chat():
                if page.locator('#dialog').evaluate('e=>e.open'):page.click('#close')
            def ask(prompt,files=None):
                """Send one message and return the displayed answer with the engine request, if any."""
                chat();before=len(Engine.chats)
                if files:page.locator('#attachment').set_input_files(files)
                previous=page.evaluate('job.id||""')
                page.fill('#prompt',prompt);page.click('#generate')
                page.wait_for_function('old=>job.id&&job.id!==old&&["done","error"].includes(job.state)',arg=previous,timeout=20000)
                state=page.evaluate('({state:job.state,text:job.text,message:job.message})')
                assert state['state']=='done',state
                new=Engine.chats[before:]
                return state['text'],new[-1] if new else None
            def sent(prompt):
                request=ask(prompt)[1];assert request,'No request reached the engine'
                return json.dumps(request['messages'],ensure_ascii=False)
            def fold(kind):
                settings()
                box=page.locator(f'#{kind}-enabled').locator('xpath=ancestor::details[1]')
                if not box.evaluate('e=>e.open'):box.locator('summary').click()
            def switch(selector,value):
                with page.expect_response('**/api/assistant/change') as reply:page.locator(selector).set_checked(value)
                assert reply.value.ok
            def put(kind,name,content,enabled=True):
                fold(kind);page.click(f'#{kind}-add')
                write(name,content,enabled)
            def write(name,content,enabled=True):
                page.fill('#assistant-name',name);page.fill('#assistant-content',content)
                page.locator('#assistant-entry-enabled').set_checked(enabled)
                with page.expect_response('**/api/assistant/change') as reply:page.click('#assistant-editor button[type=submit]')
                assert reply.value.ok,reply.value.text()
            def edit(kind,name):
                fold(kind)
                page.locator(f'#{kind}-items .assistant-entry').filter(has_text=name).get_by_role('button',name='Modifier').click()

            # One colour per section and red only on destructive actions.
            settings()
            colours=page.evaluate('''()=>{const seen={};
              for(const s of document.querySelectorAll('#dialog .settings-section'))
                for(const i of s.querySelectorAll('.setting-icon')){
                  const danger=i.dataset.glyph==='trash',key=danger?'danger':s.dataset.tone;
                  if(i.closest('button.primary'))continue;
                  (seen[key]??=new Set()).add(getComputedStyle(i).getPropertyValue('--glyph-ink').trim())}
              return Object.fromEntries(Object.entries(seen).map(([k,v])=>[k,[...v]]))}''')
            assert set(colours)=={'app','assistant','ai','danger'} and all(len(v)==1 for v in colours.values()),colours
            assert len({v[0] for v in colours.values()})==4,colours
            gear=page.evaluate("fetch('settings-icons.svg').then(r=>r.text()).then(t=>new DOMParser().parseFromString(t,'image/svg+xml').querySelector('#settings path').getAttribute('d'))")
            assert gear.count('L')+gear.count('C')>=32,'The settings symbol is not a toothed wheel'
            assert 'Paramètres' in page.locator('#settings').inner_text()
            print('PASS roue crantée, une couleur par rubrique, rouge réservé aux suppressions')

            # Themes change the actual page and survive a reload.
            seen=set()
            for theme in ('light','oled','dark'):
                settings();page.select_option('#theme-select',theme);page.reload()
                page.locator('#models option[value="local:1"]').wait_for(state='attached')
                assert page.locator('html').get_attribute('data-theme')==theme
                seen.add(page.evaluate('getComputedStyle(document.body).backgroundColor'))
            assert len(seen)==3 and 'rgb(0, 0, 0)' in seen,seen
            print('PASS trois thèmes : couleur réelle du fond, conservée après rechargement')

            ask('Bonjour')
            sizes=[]
            for size in ('compact','normal','large'):
                settings();page.select_option('#type-size',size)
                sizes.append(page.locator('#feed :is(#result,.message,pre,p)').first.evaluate('e=>parseFloat(getComputedStyle(e).fontSize)'))
            assert sizes[0]<sizes[1]<sizes[2],sizes
            page.reload();page.locator('#models option[value="local:1"]').wait_for(state='attached')
            assert page.locator('#type-size').input_value()=='large'
            settings();page.select_option('#type-size','normal')
            print('PASS taille des messages réellement appliquée :',sizes)

            # Memory reaches the model only when both switches allow it.
            put('memory','Boisson','Je préfère le thé vert')
            assert 'thé vert' in sent('Question une')
            fold('memory');switch('#memory-enabled',False)
            assert 'thé vert' not in sent('Question deux')
            assert 'désactivée' in ask('/memoriser Rien')[0]
            fold('memory');switch('#memory-enabled',True)
            edit('memory','Boisson');write('Boisson','Je préfère le café noir')
            text=sent('Question trois');assert 'café noir' in text and 'thé vert' not in text
            edit('memory','Boisson');write('Boisson','Je préfère le café noir',False)
            assert 'café noir' not in sent('Question quatre')
            assert 'Information mémorisée' in ask('Souviens-toi que mon chat est roux')[0]
            assert 'chat est roux' in sent('Question cinq')
            fold('memory')
            page.locator('#memory-items .assistant-entry').filter(has_text='roux').get_by_role('button',name='Supprimer').click()
            expect(page.locator('#memory-items')).not_to_contain_text('roux')
            assert '"system"' not in sent('Question six')
            print('PASS mémoire : ajout, modification, élément désactivé, suppression et interrupteur vérifiés dans la demande')

            # Skills, including the review step after an import.
            put('skills','Ton','Réponds toujours en rimes')
            assert 'en rimes' in sent('Compétence une')
            fold('skills');switch('#skills-enabled',False)
            assert 'en rimes' not in sent('Compétence deux')
            fold('skills');switch('#skills-enabled',True)
            page.locator('#skills-import').set_input_files({'name':'tableaux.md','mimeType':'text/markdown','buffer':'# Tableaux\nUtilise des tableaux'.encode()})
            expect(page.locator('#skills-items')).to_contain_text('tableaux')
            assert 'des tableaux' not in sent('Compétence trois')
            edit('skills','tableaux');write('tableaux','Utilise des tableaux')
            assert 'des tableaux' in sent('Compétence quatre')
            fold('skills');page.click('#skills-clear');expect(page.locator('#skills-items')).to_contain_text('Aucun élément')
            assert 'des tableaux' not in sent('Compétence cinq')
            print('PASS compétences : création, import Markdown à valider, activation et suppression')

            # Built-in and custom tools never reach the model.
            before=len(Engine.chats)
            year=page.evaluate('String(new Date().getFullYear())')
            for tool,prompt,wanted in (('calcul','/calcul (2+3)*4-1','19'),('date','/date',year),('texte','/texte un deux trois','3 mot(s) · 13 caractère(s)')):
                assert wanted in ask(prompt)[0],tool
                fold('plugins');switch('#tool-'+tool,False)
                assert 'désactivé' in ask(prompt)[0],tool
                fold('plugins');switch('#tool-'+tool,True)
                assert wanted in ask(prompt)[0],tool
            for name,operation,wanted in (('maj','upper','BONJOUR ÉTÉ'),('minuscules','lower','bonjour été'),('envers','reverse','étÉ ruojnoB'),('compte','count','2 mot(s)')):
                put('plugins',name,operation)
                assert wanted in ask(f'/{name} Bonjour Été')[0],name
            edit('plugins','/maj');write('maj','lower')
            assert ask('/maj ABC')[0]=='abc'
            fold('plugins');switch('#plugins-enabled',False)
            assert 'désactivés' in ask('/calcul 1+1')[0] and 'désactivés' in ask('/maj ABC')[0]
            fold('plugins');switch('#plugins-enabled',True)
            page.locator('#plugins-import').set_input_files({'name':'p.json','mimeType':'application/json','buffer':b'{"command":"retourne","operation":"reverse"}'})
            expect(page.locator('#plugins-items')).to_contain_text('/retourne')
            assert 'désactivé' in ask('/retourne abc')[0]
            edit('plugins','/retourne');write('retourne','reverse')
            assert ask('/retourne abc')[0]=='cba'
            fold('plugins')
            page.locator('#plugins-import').set_input_files({'name':'p.json','mimeType':'application/json','buffer':b'{"command":"pirate","operation":"exec"}'})
            expect(page.locator('#assistant-status')).to_contain_text('non autorisée')
            assert len(Engine.chats)==before,'A local tool was sent to the model'
            print('PASS plugins : trois outils intégrés, quatre transformations, import JSON, refus et interrupteurs')

            # Model options are the ones the engine receives.
            chat();page.click('#text-settings summary')
            page.select_option('#context','8192');page.select_option('#tokens','256');page.select_option('#residency','300')
            request=ask('Options')[1]
            assert request['options']['num_ctx']==8192 and request['options']['num_predict']==256,request['options']
            assert str(request['keep_alive']).startswith('300') or request['keep_alive']=='5m0s',request['keep_alive']
            print('PASS contexte, longueur maximale et libération du modèle transmis au moteur')

            # Attachments: the three pickers and their real content.
            chat();page.click('#attachments summary');page.wait_for_timeout(300) # opening motion
            boxes=[t.bounding_box() for t in page.locator('[data-attach]').all()]
            assert len(boxes)==3 and len({round(b['height']) for b in boxes})==1 and len({round(b['y']) for b in boxes})==1,boxes
            assert max(b['width'] for b in boxes)-min(b['width'] for b in boxes)<1,boxes
            with page.expect_file_chooser() as chooser:page.locator('[data-attach]').nth(1).click()
            chooser.value.set_files({'name':'notes.txt','mimeType':'text/plain','buffer':'Le code secret est 4271'.encode()})
            expect(page.locator('#attached')).to_contain_text('notes.txt')
            page.click('#attachments summary')
            with page.expect_file_chooser() as chooser:page.locator('[data-attach]').first.click()
            assert 'image/png' in chooser.value.element.get_attribute('accept')
            chooser.value.set_files({'name':'point.png','mimeType':'image/png','buffer':PNG})
            expect(page.locator('#attachment-count')).to_have_text('(2)')
            request=ask('Que dit ce fichier ?')[1]
            assert '4271' in json.dumps(request['messages'])
            images=[i for m in request['messages'] for i in m.get('images',[])]
            assert images and base64.b64decode(images[-1])[:4] in (b'\x89PNG',b'\xff\xd8\xff\xe0'),images
            print('PASS pièces jointes : tuiles alignées, document lu et image transmise au modèle')

            settings();page.click('#webui-copy')
            expect(page.locator('#webui-copy')).to_have_text('Lien copié')
            assert page.evaluate('navigator.clipboard.readText()').rstrip('/')==page.url.rstrip('/')
            page.uncheck('#update-auto');checks.clear();page.reload();page.locator('#models option[value="local:1"]').wait_for(state='attached')
            page.wait_for_timeout(2500);assert not checks,'Automatic lookup ran although it is off'
            settings();page.click('#update-check');page.wait_for_timeout(500);assert checks,'Manual lookup did nothing'
            checks.clear();page.check('#update-auto');page.wait_for_timeout(2500);assert checks,'Automatic lookup did not restart'
            print('PASS lien WebUI copié, recherche automatique réellement arrêtée puis reprise')

            settings();page.click('#benchmark')
            expect(page.locator('#maintenance')).to_contain_text(re.compile(r'\d+[.,]\d+ *(tokens|t)/s'),timeout=20000)
            print('PASS mesure de vitesse :',page.locator('#maintenance').inner_text()[:120].replace('\n',' '))

            chat();page.fill('#prompt','Longue réponse');page.click('#generate')
            expect(page.locator('#result')).to_contain_text('Premier mot',timeout=10000)
            page.click('#stop')
            page.wait_for_function('()=>!busy()',timeout=15000);Engine.hold.set()
            assert ask('Après arrêt')[0]=='Bonjour'
            print('PASS arrêt d’une réponse puis nouvelle demande')

            # A full restart keeps the profile and the conversations.
            put('memory','Ville','J’habite à Lyon')
            server.terminate();server.wait(timeout=8)
            server,url=launch(binary,root,base)
            page.goto(url);page.locator('#models option[value="local:1"]').wait_for(state='attached')
            assert 'habite à Lyon' in sent('Après redémarrage')
            assert ask('/retourne abc')[0]=='cba'
            page.click('#history-open');expect(page.locator('#outputs')).to_contain_text('Bonjour')
            print('PASS redémarrage : mémoire, plugins et discussions conservés')
            assert not errors,errors
        finally:
            Engine.hold.set();browser.close();server.terminate();server.wait(timeout=8);engine.shutdown()

if __name__=='__main__':run()
