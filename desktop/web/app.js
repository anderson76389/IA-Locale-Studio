'use strict';const $=id=>document.getElementById(id);let updateWorking=false,updateOffer=null,updateStaged='',updateError='',autoUpdateNext=0,autoUpdateTimer=null,updateCheckError='',checkedVersion='',updateChecking=false;let assistantProfile=null,assistantEdit=null;let hardwareProfile=null,enginePlanning=false,engineAMDChosen=false,resourceInfo=null,resourceLoading=false,resumeWorking=false;let token='',kind='texte',status={},job={},timer=null,threads={},pending=null;const config={texte:['Créer du texte','Discutez avec un modèle local via Ollama.'],code:['Créer du code','Programmez avec un modèle local via Ollama.'],image:['Créer une image','Utilisez un workflow ComfyUI compatible.'],video:['Créer une vidéo','Utilisez un workflow vidéo ComfyUI compatible.'],musique:['Créer de la musique','Utilisez un workflow audio ou musical ComfyUI compatible.']};const textMode=()=>kind==='texte'||kind==='code';const busy=()=>job.state==='running'||job.state==='stopping';async function api(path,body){const r=await fetch('/api/'+path,{method:body===undefined?'GET':'POST',headers:{'X-Studio-Token':token,...(body===undefined?{}:{'Content-Type':'application/json'})},...(body===undefined?{}:{body:JSON.stringify(body)})});const v=await r.json();if(!r.ok)throw Error(v.error||'HTTP '+r.status);return v}function msg(v){$('feedback').textContent=v}$('attachment').onchange=()=>{syncAttachments();$('attachments').open=false};
$('copy-result').onclick = async () => {
  try {
    await navigator.clipboard.writeText(lastRawAnswer||$('result').textContent);
    iconOnly($('copy-result'),'check','Copié');
    setTimeout(()=>iconOnly($('copy-result'),'copy','Copier'),1600);
  } catch {
    window.getSelection().selectAllChildren($('result'));
    msg('Texte sélectionné. Utilisez la commande Copier.');
  }
};
function syncWorkshopButtons(){
  // Output files can arrive while the history entry is still being saved.
  const locked=preparing||busy();
  for(const tab of $('tabs').querySelectorAll('button[data-kind]')){
    if(tab.disabled!==locked)tab.disabled=locked;
  }
}
let uploadingGGUF=false;
function ggufControls(){
  const locked=uploadingGGUF||busy();
  $('gguf-file').disabled=locked;
  $('gguf-name').disabled=locked;
  $('gguf-import').disabled=locked||!token||!!status.ollama_error||!$('gguf-file').files.length;
  $('gguf-cancel').hidden=!(busy()&&job.kind==='gguf');
  $('gguf-cancel').disabled=job.state==='stopping';
}
$('gguf-cancel').onclick=()=>$('stop').click();
$('gguf-file').onchange=()=>{
  const file=$('gguf-file').files[0];
  $('gguf-name').value=file?file.name.replace(/\.gguf$/i,'').toLowerCase()
    .replace(/[^a-z0-9_-]+/g,'-').replace(/^[-_]+/,'').slice(0,63):'';
  $('gguf-feedback').textContent=file?(file.size/1073741824).toFixed(2)+' Gio · '+(status.ollama_error?'Démarrez Ollama pour importer.':'Prêt à vérifier le fichier.'):'';
  ggufControls();
};
$('gguf-form').onsubmit=async e=>{
  e.preventDefault();
  const file=$('gguf-file').files[0],name=$('gguf-name').value.trim().toLowerCase();
  if(!file||busy()||uploadingGGUF)return;
  const feedback=$('gguf-feedback');
  uploadingGGUF=true;
  ggufControls();
  try{
    if(!/^[a-z0-9][a-z0-9._-]{0,62}$/.test(name)||/cloud|\.\./.test(name))
      throw Error('Choisissez un nom simple en lettres et chiffres, sans espace ni « cloud ».');
    if((status.models||[]).some(m=>(m.name||m.model).toLowerCase().replace(/:latest$/,'')===name))
      throw Error('Ce nom existe déjà dans Ollama. Choisissez un autre nom.');
    if(!/\.gguf$/i.test(file.name)||/mmproj|-\d{5}-of-\d{5}\.gguf$/i.test(file.name))
      throw Error('Sélectionnez un GGUF complet, sans fichier de projection ni partie numérotée.');
    if(file.size<=24||file.size>256*1073741824)throw Error('Fichier incomplet ou supérieur à 256 Gio.');
    const header=new DataView(await file.slice(0,24).arrayBuffer());
    if(header.getUint32(0)!==0x47475546||![2,3].includes(header.getUint32(4,true))||
       !(header.getUint32(8)||header.getUint32(12)))throw Error('Un modèle GGUF v2 ou v3 avec ses poids est requis.');
    feedback.textContent='Vérification du fichier sur ce PC…';
    schedulePoll(250);
    const response=await fetch('/api/gguf?model='+encodeURIComponent(name),{
      method:'POST',headers:{'X-Studio-Token':token,'Content-Type':'application/octet-stream'},body:file
    });
    const data=await response.json();
    if(!response.ok)throw Error(data.error||'Import impossible.');
  }catch(error){feedback.textContent=error.message}
  finally{uploadingGGUF=false;ggufControls();schedulePoll(0)}
};
function renderGGUF(j,changed){
  $('gguf-feedback').textContent=[j.text,j.progress,j.error].filter(Boolean).join(' · ')||'Import en cours…';
  if(changed&&!busy()){
    if(j.state==='done')$('gguf-form').reset();
    refresh();
  }
}
function controls(){
  ggufControls();
  syncWorkshopButtons();
  showIdeas();
  modelHint();
  for(const button of $('pc-model-list').children)button.disabled=busy()||preparing;
  updateSend();
  syncAttachments();
  $('stop').disabled=!busy()||job.state==='stopping'||!(Object.keys(config).includes(job.kind)||job.kind==='pull'||job.kind==='gguf'||job.kind==='engine-install'||job.kind==='comfy-install');$('benchmark').disabled=busy()||!!status.ollama_error||!(status.models||[]).length;$('backup').disabled=busy();$('restore').disabled=busy()||!$('backup-list').value;$('clear').disabled=busy();$('prompt').disabled=busy();$('models').disabled=busy();$('workflow').disabled=busy();$('trusted').disabled=busy();$('pull').disabled=busy()||!!status.ollama_error;$('start-ollama').disabled=busy()||!status.ollama_setup?.can_start;$('install-ollama').disabled=busy()||enginePlanning||!status.ollama_setup?.can_install;$('engine-amd').disabled=busy()||enginePlanning;$('cancel-engine-install').hidden=!(busy()&&job.kind==='engine-install');$('cancel-engine-install').disabled=job.state==='stopping';$('apply-hardware').disabled=busy()||!hardwareProfile?.model_budget||!textMode();for(const key of ['update-check','update-download','update-apply'])$(key).disabled=busy()||updateWorking;renderUpdateBanner();resourceControls();const canContinue=job.state==="stopped"&&job.continuable&&job.kind===kind;$("continue-response").hidden=!canContinue;$("continue-response").disabled=busy()||resumeWorking||!!status.ollama_error;}
function preference(key,fallback=''){try{return localStorage.getItem('claude-'+key)??fallback}catch{return fallback}}
function savePreference(key,value){try{localStorage.setItem('claude-'+key,value)}catch{}}
function candidateVersion(){
 const a=updateOffer?.available?updateOffer.latest:'';
 if(job.kind==='update'&&busy())return a||updateStaged;
 if(!a)return updateStaged;
 if(!updateStaged)return a;
 const x=a.split('.').map(Number),y=updateStaged.split('.').map(Number);
 for(let i=0;i<3;i++){if(x[i]!==y[i])return x[i]>y[i]?a:updateStaged}
 return updateStaged;
}
function renderUpdateBanner(){
 const version=candidateVersion();
 const active=job.kind==='update'&&busy();
 const ready=!!updateStaged&&version===updateStaged&&!active;
 const visible=!!version&&(active||preference('dismissed-update')!==version);
 $('update-banner').hidden=!visible;
 if(!visible)return;
 $('banner-title').textContent=active?'Mise à jour en cours':ready?'Mise à jour téléchargée':'Mise à jour disponible';
 $('banner-detail').textContent='Claude '+version+' · '+(active?(job.progress||job.text||'Vérification…'):ready?'Prête à installer':updateError||((updateOffer?.size||0)/1e6).toFixed(1)+' Mo');
 $('banner-action').textContent=active?'Téléchargement…':ready?'Installer et redémarrer':'Télécharger';
 $('banner-action').disabled=busy()||updateWorking;
 $('banner-dismiss').disabled=active;
 const percent=active?/^(\d{1,3}) %/.exec(job.progress||''):null;
 $('banner-progress').hidden=!percent;
 if(percent)$('banner-progress').value=Math.min(100,Number(percent[1]));
}
async function updateVersion(){
 try{
  const v=await api('update/version');$('app-version').textContent=v.version;
  if(!updateOffer){
   try{
    const cached=JSON.parse(preference('update-cache','null'));
    if(cached&&cached.current===v.version&&Date.now()>=cached.time&&Date.now()-cached.time<86400000&&Number.isFinite(cached.size)&&cached.size>0&&/^\d+\.\d+\.\d+$/.test(cached.latest)){
     updateOffer=cached;checkedVersion=cached.available?'':v.version;$('update-download').hidden=!cached.available;
    }
   }catch{}
  }
  const staged=await api('update/staged');updateStaged=staged.version||'';
  $('update-apply').hidden=!updateStaged;
  renderUpdateBanner();
 }catch(e){$('update-status').textContent=e.message}
}
function updateMessage(v){$('update-status').textContent=v}
async function checkUpdate(automatic=false){
 if(updateWorking)return;
 if(!automatic){savePreference('dismissed-update','');updateError=''}
 updateWorking=true;updateChecking=true;controls();
 try{
  if(!automatic)updateMessage('Recherche de la dernière version…');
  const offer=await api('update/check',{});
  if(automatic&&preference('auto-updates','true')==='false')return;
  updateOffer=offer;updateError='';updateCheckError='';checkedVersion=offer.available?'':offer.current;
  savePreference('update-cache',JSON.stringify({...offer,time:Date.now()}));
  $('app-version').textContent=offer.current;
  $('update-download').hidden=!offer.available;
  if(!automatic){savePreference('dismissed-update','');}
  updateMessage(offer.available?'Claude '+offer.latest+' disponible ('+(offer.size/1e6).toFixed(1)+' Mo).':'Claude est à jour.');
 }catch(e){updateCheckError=e.message;checkedVersion='';updateMessage('Recherche indisponible : '+e.message+' — les fonctions locales restent disponibles.')}
 finally{
  updateWorking=false;updateChecking=false;
  autoUpdateNext=Date.now()+(updateCheckError?90000:1800000);scheduleAutoCheck();
  controls()
 }
}
async function downloadUpdate(){
 if(busy()||updateWorking||!updateOffer?.available)return;
 if(!confirm('Télécharger Claude '+updateOffer.latest+' et vérifier son empreinte ?'))return;
 updateWorking=true;updateError='';controls();
 try{
  const j=await api('update/download',{version:updateOffer.latest});render(j);
  $('update-download').hidden=true;updateMessage('Téléchargement et vérification…');
 }catch(e){updateError=e.message;updateMessage(e.message)}
 finally{updateWorking=false;controls()}
}
async function applyUpdate(){
 if(busy()||updateWorking||!updateStaged)return;
 if(!confirm('Installer la version '+updateStaged+' et redémarrer Claude ? Les données restent dans le même dossier.'))return;
 updateWorking=true;controls();
 try{
  const expected=updateStaged;
  await api('update/apply',{version:expected});updateMessage('Redémarrage en cours…');
  for(let i=0;i<45;i++){
   await new Promise(r=>setTimeout(r,1500));
   try{const sess=await api('session');token=sess.token;const v=await api('update/version');if(v.version===expected){location.reload();return}}catch{}
  }
  updateMessage('Redémarrage non confirmé. Rouvrez Claude ; la sauvegarde de l’exécutable précédent est conservée en cas d’échec.');
 }catch(e){updateError=e.message;updateMessage(e.message)}
 finally{updateWorking=false;controls()}
}
function isAssistantCommand(text){
 const q=text.trim();
 if(/^(?:\/m[eé]moriser |souviens-toi que |mémorise que )/i.test(q))return true;
 const m=/^\/([a-z][a-z0-9_-]{1,23})(?:\s|$)/i.exec(q);
 if(!m)return false;
 return ['calcul','date','texte'].includes(m[1].toLowerCase())||(assistantProfile?.plugins||[]).some(e=>e.name===m[1].toLowerCase())
}
const themes=['light','dark','oled'];
function applyTheme(theme){
 if(!themes.includes(theme))theme='dark';
 document.documentElement.dataset.theme=theme;$('theme-select').value=theme;$('selected-theme-icon').replaceChildren(settingIcon(theme==='light'?'sun':theme==='oled'?'oled':'moon'));savePreference('theme',theme)
}
$('theme-select').onchange=()=>applyTheme($('theme-select').value);
applyTheme(preference('theme','dark'));
function assistantStatus(text){$('assistant-status').textContent=text}
function assistantTitle(kind){return kind==='memory'?'Mémoire':kind==='skills'?'Compétence':'Plugin'}
function openAssistantEditor(kind,entry=null){
 assistantEdit={kind,id:entry?.id||''};
 $('assistant-editor-title').textContent=(entry?'Modifier · ':'Ajouter · ')+assistantTitle(kind);
 $('assistant-name').value=entry?.name||'';$('assistant-content').value=entry?.content||'';
 $('assistant-entry-enabled').checked=entry?.enabled??true;
 $('assistant-editor-hint').textContent=kind==='plugins'?'Commande en minuscules sans / ; opération : upper, lower, trim, count ou reverse.':'Contenu enregistré localement ; désactivez l’élément pour ne plus l’utiliser.';
 $('assistant-editor').hidden=false;
 $('assistant-editor').scrollIntoView({block:'nearest'});
 $('assistant-name').focus();
}
function closeAssistantEditor(){assistantEdit=null;$('assistant-editor').hidden=true}
$('assistant-cancel').onclick=closeAssistantEditor;
async function assistantChange(change){
 if(busy()){assistantStatus('Attendez la fin de l’opération.');return false}
 try{assistantProfile=await api('assistant/change',change);renderAssistant();assistantStatus('Paramètres enregistrés.');controls();return true}
 catch(e){assistantStatus(e.message);return false}
}
// Static local SVG symbols; untrusted titles and content remain text nodes.
function settingIcon(glyph){
 const ns='http://www.w3.org/2000/svg';
 const svg=document.createElementNS(ns,'svg'),use=document.createElementNS(ns,'use');
 svg.setAttribute('class','setting-icon');svg.setAttribute('data-glyph',glyph);
 svg.setAttribute('aria-hidden','true');svg.setAttribute('focusable','false');svg.setAttribute('viewBox','0 0 24 24');
 svg.setAttribute('fill','none');svg.setAttribute('stroke','currentColor');svg.setAttribute('stroke-width','1.8');
 svg.setAttribute('stroke-linecap','round');svg.setAttribute('stroke-linejoin','round');
 use.setAttribute('href','settings-icons.svg#'+glyph);svg.append(use);return svg
}
function settingButton(button,glyph,label){
 button.replaceChildren(settingIcon(glyph),document.createTextNode(label))
}
function renderAssistant(){
 if(!assistantProfile)return;
 for(const kind of ['memory','skills','plugins']){
  $(kind+'-enabled').checked=!!assistantProfile[kind+'_enabled'];
  const list=$(kind+'-items');list.replaceChildren();
  const values=assistantProfile[kind]||[];
  if(!values.length){const empty=document.createElement('p');empty.className='hint';empty.textContent='Aucun élément enregistré.';list.append(empty)}
  for(const entry of values){
   const row=document.createElement('div');row.className='assistant-entry';
   const copy=document.createElement('div'),title=document.createElement('strong'),detail=document.createElement('span');
   title.textContent=(kind==='plugins'?'/':'')+entry.name;detail.textContent=(entry.enabled?'Activé':'Désactivé')+' · '+entry.content.slice(0,160);
   const text=document.createElement('div');text.className='assistant-entry-copy';text.append(title,detail);
   copy.className='assistant-entry-heading';copy.append(settingIcon(kind==='memory'?'memory':kind==='skills'?'skills':'plugin'),text);
   const actions=document.createElement('div');actions.className='line wrap';
   const edit=document.createElement('button');edit.type='button';settingButton(edit,'edit','Modifier');edit.onclick=()=>openAssistantEditor(kind,entry);
   const remove=document.createElement('button');remove.type='button';remove.className='quiet';settingButton(remove,'trash','Supprimer');
   remove.onclick=()=>{if(confirm('Supprimer définitivement cet élément ? Les discussions existantes restent intactes.'))assistantChange({kind,action:'remove',id:entry.id})};
   actions.append(edit,remove);row.append(copy,actions);list.append(row);
  }
 }
 for(const tool of ['calcul','date','texte'])$('tool-'+tool).checked=!!assistantProfile.tools?.[tool];
}
async function loadAssistant(){try{assistantProfile=await api('assistant');renderAssistant();controls()}catch(e){assistantStatus(e.message)}}
for(const kind of ['memory','skills','plugins']){
 $(kind+'-enabled').onchange=async e=>{if(!await assistantChange({kind,action:'toggle',enabled:e.target.checked}))renderAssistant()};
 $(kind+'-add').onclick=()=>openAssistantEditor(kind);
 $(kind+'-clear').onclick=()=>{if(confirm('Supprimer tous les éléments de cette catégorie ?'))assistantChange({kind,action:'clear'})};
}
for(const tool of ['calcul','date','texte'])$('tool-'+tool).onchange=async e=>{if(!await assistantChange({kind:'plugins',action:'tool',name:tool,enabled:e.target.checked}))renderAssistant()};
$('assistant-editor').onsubmit=async e=>{
 e.preventDefault();if(!assistantEdit)return;
 if(await assistantChange({...assistantEdit,action:'put',name:$('assistant-name').value,content:$('assistant-content').value,enabled:$('assistant-entry-enabled').checked}))closeAssistantEditor()
};
for(const kind of ['skills','plugins'])$(kind+'-import').onchange=async e=>{
 const file=e.target.files[0];e.target.value='';if(!file)return;
 try{
  if(file.size>16384)throw Error('Fichier limité à 16 Kio.');
  const raw=await file.text();let name=file.name.replace(/\.[^.]+$/,'').slice(0,80),content=raw;
  if(kind==='plugins'){
   const v=JSON.parse(raw);
   if(!v||Object.keys(v).sort().join(',')!=='command,operation'||typeof v.command!=='string'||typeof v.operation!=='string')throw Error('JSON attendu : command et operation.');
   name=v.command;content=v.operation;
  }
  if(await assistantChange({kind,action:'put',name,content,enabled:false}))assistantStatus('Import terminé · élément désactivé jusqu’à validation.')
 }catch(err){assistantStatus(err.message)}
};
function updateSend(){
 const prompt=$('prompt').value;
 const command=textMode()&&isAssistantCommand(prompt);
 const available=textMode()?(!status.ollama_error&&!!$('models').value):(!status.comfy_error&&!!status.comfy_stats);
 $('models').required=textMode()&&!command;
 $('generate').disabled=busy()||!prompt.trim()||(!available&&!command);
}
$('prompt').addEventListener('input',updateSend);
$('webui-address').textContent=location.origin+'/';
$('webui-copy').onclick=async()=>{try{await navigator.clipboard.writeText(location.origin+'/');settingButton($('webui-copy'),'check','Lien copié')}catch{assistantStatus('Adresse : '+location.origin+'/')}};
$('update-auto').checked=preference('auto-updates','true')!=='false';
$('update-auto').onchange=()=>{
 savePreference('auto-updates',String($('update-auto').checked));
 if($('update-auto').checked){autoUpdateNext=0;autoCheck()}else{clearTimeout(autoUpdateTimer);renderUpdateBanner()}
};
function scheduleAutoCheck(){
 clearTimeout(autoUpdateTimer);
 if(!$('update-auto').checked||document.hidden)return;
 autoUpdateTimer=setTimeout(autoCheck,Math.max(500,autoUpdateNext-Date.now()))
}
function autoCheck(){
 if(!token||!$('update-auto').checked||document.hidden)return;
 if(navigator.onLine===false){autoUpdateNext=Date.now()+60000;scheduleAutoCheck();return}
 if(updateWorking){autoUpdateNext=Date.now()+30000;scheduleAutoCheck();return}
 if(Date.now()<autoUpdateNext){scheduleAutoCheck();return}
 void checkUpdate(true)
}
$('update-check').onclick=()=>checkUpdate(false);

$('update-download').onclick=downloadUpdate;
$('update-apply').onclick=applyUpdate;
$('banner-action').onclick=()=>updateStaged&&candidateVersion()===updateStaged?applyUpdate():downloadUpdate();
$('banner-dismiss').onclick=()=>{savePreference('dismissed-update',candidateVersion());renderUpdateBanner()};
window.addEventListener('online',()=>{autoUpdateNext=0;autoCheck()});
document.addEventListener('visibilitychange',()=>{if(!document.hidden)autoCheck();else clearTimeout(autoUpdateTimer)});
// Only keep text in this tab. File inputs and workflow consent always reset.
const drafts = new Map();
const examples = {
  texte: [['Rédiger un e-mail', 'Rédige un e-mail court et chaleureux pour remercier une équipe après un projet.'], ['Organiser une semaine', 'Propose un planning sur sept jours pour apprendre la photographie en 20 minutes par jour.'], ['Expliquer simplement', 'Explique le fonctionnement d’une éclipse solaire avec une analogie simple.']],
  code: [['Écrire une fonction', 'Écris une fonction Python qui déduplique une liste en conservant son ordre.'], ['Préparer des tests', 'Propose des tests unitaires pour une fonction qui valide une adresse e-mail.']],
  image: [['Paysage au crépuscule', 'Un lac alpin au crépuscule, brume légère et reflets cuivrés, photographie argentique.'], ['Illustration botanique', 'Planche botanique de fougères à l’aquarelle sur papier ivoire.']],
  video: [['Travelling en forêt', 'Travelling lent entre des pins dans la brume du matin.'], ['Bord de mer', 'Plan fixe sur une vague qui se retire du sable noir au coucher du soleil.']],
  musique: [['Piano intimiste', 'Piano feutré en ré mineur, tempo lent, ambiance intimiste.'], ['Jazz de nuit', 'Jazz instrumental nocturne, contrebasse, piano et batterie aux balais.']]
};
// Device preferences contain model names and opaque thread IDs only.
function remember(key, value) {
  try {
    if (value === null) localStorage.removeItem('claude-'+key);
    else localStorage.setItem('claude-'+key,value);
  } catch { msg('Préférences indisponibles dans ce navigateur.'); }
}
function restoreChoice(field, key) {
  const name=preference(key);
  if(name && Array.from(field.options).some(o=>o.value===name))field.value=name;
}
// The local desktop process owns this inventory. The phone's WebUI
// reads a different endpoint and never writes an Ollama preference.
function pcName(){
  return ({windows:'Windows',linux:'Linux'})[status.platform]||'Ce PC';
}
function restorePCChoice(){
  const field=$('models');
  if(!field.querySelector('optgroup'))return;
  field.querySelector(':scope > option[value=""]')?.remove();
  const saved=preference('model.'+kind);
  field.selectedIndex=0;
  if(saved){
    field.value=saved;
    if(field.selectedIndex<0){
      field.prepend(new Option('Modèle indisponible · en choisir un autre',''));
      field.selectedIndex=0;
    }
  }
}
function refreshPCModels(){
  const field=$('models'),models=status.models||[];
  const group=document.createElement('optgroup');
  group.label=pcName()+' · Ollama';
  for(const m of models){
    const name=m.name||m.model;
    group.append(new Option(name+' · '+(m.size/1e9).toFixed(1)+' Go',name));
  }
  field.replaceChildren(models.length?group:new Option('Aucun modèle Ollama installé',''));
  if(textMode()&&models.length)restorePCChoice();
  showPCModels();
}
function showPCModels(){
  const chat=textMode(),models=status.models||[],filter=$('pc-model-filter');
  const type=({texte:'Texte',code:'Code',image:'Image',video:'Vidéo',musique:'Musique'})[kind];
  $('pc-model-title').textContent=pcName()+' · '+(chat?'Ollama':'ComfyUI')+' · '+type;
  filter.hidden=!chat||models.length<2;
  $('gguf-panel').hidden=!chat;
  $('pull-form').closest('details').hidden=!chat;
  $('model-advice').hidden=!chat;
  const list=$('pc-model-list'),note=$('pc-model-note');
  list.replaceChildren();
  if(!chat){
    note.textContent='Dans l’atelier '+type+', utilise la détection des modèles de ComfyUI sur ce PC.';
    return;
  }
  const query=filter.hidden?'':filter.value.trim().toLowerCase();
  for(const m of models){
    const name=m.name||m.model;
    if(!name.toLowerCase().includes(query))continue;
    const button=document.createElement('button'),label=document.createElement('span'),size=document.createElement('small');
    button.type='button';
    button.value=name;
    button.setAttribute('aria-pressed',String(name===$('models').value));
    label.textContent=name;
    size.textContent=[m.details?.family,(m.size/1073741824).toFixed(2)+' Gio',hardwareProfile?.model_budget&&m.size>hardwareProfile.model_budget?'Mémoire limitée':''].filter(Boolean).join(' · ');
    label.append(size);button.append(label);
    button.disabled=busy()||preparing;
    button.onclick=()=>{
      if(!textMode()||busy()||preparing)return;
      $('models').value=name;
      if(!$('models').value)return;
      $('models').dispatchEvent(new Event('change'));
      $('back-chat').click();
    };
    list.append(button);
  }
  note.textContent=list.childElementCount?'':models.length?'Aucun résultat':status.ollama_error?'Ollama est indisponible sur ce PC.':'Aucun modèle Ollama installé sur ce PC.';
}
$('pc-model-filter').oninput=showPCModels;
function modelHint(){
  const size=status.models?.find(m=>(m.name||m.model)===$('models').value)?.size;
  const budget=hardwareProfile?.model_budget;
  const hint=$('model-fit');
  const bar=$('budget-bar');
  bar.hidden=!size||!budget;
  if(!bar.hidden){bar.max=budget;bar.value=Math.min(size,budget);bar.high=budget*.85;bar.optimum=0}
  $('models').title=(!size?'':(size/1073741824).toFixed(1)+' Gio sur disque')+(budget?' · Budget estimé '+(budget/1073741824).toFixed(1)+' Gio':'');
  if(budget===0&&hardwareProfile?.preferred_gpu){hint.textContent='Mémoire vidéo saturée. Libère de la mémoire avant la génération.';hint.classList.add('warning');return}
  hint.textContent=size && budget ? (size>budget?'Risque de saturation · ':'')+
    (size/1073741824).toFixed(1)+' Gio sur disque · budget estimé '+(budget/1073741824).toFixed(1)+' Gio hors contexte' : '';
  hint.classList.toggle('warning',!!budget && size>budget);
}
function filterHistory(){
  const query=$('thread-search').value.trim().toLocaleLowerCase('fr');
  const list=$('outputs');
  let matches=0;
  for(const item of list.children){
    item.hidden=!item.matchesQuery(query);
    if(!item.hidden)matches++;
  }
  $('no-match').hidden=!!matches||!list.children.length;
}
function addPin(box,thread,turns){
  const key='pin.'+thread;
  const title=box.querySelector('summary');
  const button=document.createElement('button');
  const labels=turns.map(t=>t.prompt.toLocaleLowerCase('fr'));
  box.matchesQuery=query=>labels.some(s=>s.includes(query));
  function paint(){
    const pinned=preference(key)==='1';
    box.classList.toggle('pinned',pinned);
    button.textContent=pinned?'Désépingler':'Épingler';
    button.setAttribute('aria-pressed',String(pinned));
    title.setAttribute('aria-label',(pinned?'Épinglé · ':'')+title.textContent);
  }
  button.onclick=()=>{remember(key,box.classList.contains('pinned')?null:'1');paint();renderRecent()};
  box.append(button);paint();
}
$('thread-search').oninput=filterHistory;
$('history-open').onclick=()=>{$('history-panel').showModal();$('thread-search').focus()};
$('history-close').onclick=()=>$('history-panel').close();
$('history-panel').addEventListener('close',()=>{$('thread-search').value='';filterHistory()});
for(const id of ['image-checkpoint','video-model','video-clip','video-vae','music-model']){
  $(id).addEventListener('change',()=>remember(id,$(id).value));
}
const form=$('generate-form');
const welcome={
 texte:['Comment puis-je t’aider ?', 'Écris, résume ou explore une idée avec ton modèle local.'],
 code:['Qu’allons-nous coder ?', 'Décris ton projet ou ouvre des fichiers dans l’éditeur.'],
 image:['Créer une image','Choisis ton modèle et décris la scène.'],
 video:['Créer une vidéo','Décris la scène, le mouvement et le cadrage.'],
 musique:['Créer de la musique','Choisis une ambiance et un rythme.']
};
const messagesArea=$('feed');
const atEnd=()=>messagesArea.scrollHeight-messagesArea.scrollTop-messagesArea.clientHeight<80;
function updateJump(){ $('jump-end').hidden=!messagesArea.clientHeight||atEnd() }
$('jump-end').onclick=()=>{messagesArea.scrollTop=messagesArea.scrollHeight;updateJump()};
messagesArea.addEventListener('scroll',updateJump,{passive:true});
const jumpObserver=new ResizeObserver(updateJump);
jumpObserver.observe(messagesArea);
for(const id of ['transcript','waiting-question','result','media-preview','files'])jumpObserver.observe($(id));
const feed=messagesArea;
function bottom(){feed.scrollTop=feed.scrollHeight}
function resizePrompt(){
 if(CSS.supports('field-sizing','content'))return;
 const field=$('prompt');
 field.style.height='auto';
 field.style.height=Math.min(180,Math.max(48,field.scrollHeight))+'px';
}
$('prompt').addEventListener('input',resizePrompt);
$('prompt').addEventListener('keydown',e=>{
 if(e.key==='Enter'&&!e.isComposing&&!e.repeat&&!e.shiftKey&&!e.ctrlKey&&!e.metaKey&&!e.altKey&&
    kind==='texte'&&matchMedia('(pointer:fine)').matches){
   e.preventDefault();
   if(!$('generate').disabled)form.requestSubmit($('generate'));
 }
});
$('library-open').onclick=()=>{showPCModels();$('library').scrollIntoView();($('pc-model-filter').hidden?$('search'):$('pc-model-filter')).focus({preventScroll:true})};
$('back-chat').onclick=()=>{window.scrollTo(0,0);$('prompt').focus({preventScroll:true})};
$('type-size').value=preference('type-size','normal');
document.documentElement.dataset.typeSize=$('type-size').value;
$('type-size').onchange=()=>{
 document.documentElement.dataset.typeSize=$('type-size').value;
 remember('type-size',$('type-size').value);
};
function editPrompt(value){
 if(busy()||preparing)return;
 if($('prompt').value&&$('prompt').value!==value&&!confirm('Remplacer le brouillon actuel ?'))return;
 $('prompt').value=value;resizePrompt();controls();$('prompt').focus();
}
function messageActions(turn,body){
 const tools=node('div','','message-actions');
 const copy=node('button','','quiet');iconOnly(copy,'copy','Copier');
 copy.onclick=async()=>{
   try{await navigator.clipboard.writeText(turn.content);iconOnly(copy,'check','Copié');setTimeout(()=>iconOnly(copy,'copy','Copier'),1600)}
   catch{window.getSelection().selectAllChildren(body);msg('Texte sélectionné. Utilisez Copier.')}
 };
 tools.append(copy);
 if(turn.role==='user'){
   const edit=node('button','','quiet');iconOnly(edit,'edit','Modifier');
   edit.onclick=()=>editPrompt(turn.content);
   tools.append(edit);
 }
 return tools;
}
function lastQuestion(){
 return turnsByKind.get(kind)?.findLast(t=>t.role==='user')?.content;
}
$('retry').onclick=async()=>{
 const question=lastQuestion();
 if(!question||busy()||preparing||isAssistantCommand(question))return;
 if(!confirm('Reposer cette demande dans une nouvelle discussion, sans les anciens messages ni les pièces jointes ? La discussion actuelle restera dans l’historique.'))return;
 if(($('prompt').value||source.value&&kind==='code'||$('attachment').files.length)&&!confirm('Remplacer le brouillon et les fichiers sélectionnés ?'))return;
 await $('clear').onclick();
 if(threads[kind])return;
 editPrompt(question);
 if(!$('generate').disabled)form.requestSubmit($('generate'));
};
$('save-chat').onclick=()=>{
 const lines=(turnsByKind.get(kind)||[]).map(t=>(t.role==='user'?'Vous':'Claude')+'\n'+t.content);
 const link=node('a','');
 link.href=URL.createObjectURL(new Blob([lines.join('\n\n')],{type:'text/plain;charset=utf-8'}));
 link.download='Claude-'+kind+'.txt';link.click();setTimeout(()=>URL.revokeObjectURL(link.href),30000);
};
let displayedFiles=[];
function syncAttachments(){
 const files=Array.from($('attachment').files);
 if(files.length===displayedFiles.length&&files.every((file,i)=>file===displayedFiles[i]))return;
 const strip=$('attached');
 $('attachment-count').textContent=files.length?'('+files.length+')':'';
 $('remove-files').hidden=!files.length;
 strip.hidden=!files.length;
 displayedFiles=files;
 strip.replaceChildren();
 files.forEach((file,index)=>{
  const chip=node('div','','attachment-chip');
  const label=node('span',file.name);
  label.title=file.name;
  const remove=node('button','','quiet');
  remove.type='button';
  iconOnly(remove,'close','Retirer '+file.name);
  remove.onclick=()=>{
   const selection=new DataTransfer();
   files.forEach((item,i)=>{if(index!==i)selection.items.add(item)});
   $('attachment').files=selection.files;
   syncAttachments();
   (strip.querySelectorAll('button')[index]||strip.querySelector('button')||$('prompt')).focus();
  };
  chip.append(settingIcon('file'),label,remove);
  strip.append(chip);
 });
}

function submitted(j,p,q){
 if(!j)return;
 pending={id:j.id,prompt:p,thread:q.thread};
 $('waiting-question').textContent=p;
 $('waiting-question').hidden=false;
 transcriptFor(kind,turnsByKind.get(kind)||[]);
 if($('prompt').value===p)$('prompt').value='';
 resizePrompt();bottom();
 if(!busy())render(j);
}

form.addEventListener('dragover',e=>{
  if(e.dataTransfer.types.includes('Files')){
    e.preventDefault();
    e.dataTransfer.dropEffect=textMode()&&!busy()&&!preparing?'copy':'none';
  }
});
form.addEventListener('drop',e=>{
  if(!e.dataTransfer.types.includes('Files'))return;
  e.preventDefault();
  if(!textMode()||busy()||preparing)return;
  addAttachments(e.dataTransfer.files);
});
function addAttachments(added){
 const files=new DataTransfer();
 for(const file of [...$('attachment').files,...added])files.items.add(file);
 $('attachment').files=files.files;
 $('attachments').open=false;
 controls();
}
for(const tile of document.querySelectorAll('[data-attach]'))tile.onclick=()=>{
 const picker=document.createElement('input');
 picker.type='file';picker.multiple=true;picker.accept=tile.dataset.attach;
 picker.onchange=()=>{if(textMode()&&!busy()&&!preparing){addAttachments(picker.files);$('prompt').focus()}};
 picker.click();
};
$('remove-files').onclick=()=>{$('attachment').value='';syncAttachments();$('prompt').focus()};
$('prompt').addEventListener('keydown',e=>{
  if((e.ctrlKey||e.metaKey)&&e.key==='Enter'&&!e.isComposing&&!e.repeat&&!$('generate').disabled){
    e.preventDefault();form.requestSubmit($('generate'));
  }
});

// Render only a small Markdown subset. Never parse generated HTML or fetch remote media.
function node(tag,text,cls){
  const el=document.createElement(tag);el.textContent=text;
  if(cls)el.className=cls;
  return el;
}
function formatAnswer(el,markdown){
  el.replaceChildren();
  if(markdown.length>131072){el.textContent=markdown;return}
  let fence=null,block=[],tokens=0;
  function codeBlock(){
    const raw=block.join('\n'),panel=node('section','','snippet'),bar=node('div','','line space');
    const copy=node('button','Copier le code');
    copy.type='button';
    const code=node('code','');
    copy.onclick=async()=>{
      try{await navigator.clipboard.writeText(raw);copy.textContent='Copié'}
      catch{window.getSelection().selectAllChildren(code);copy.textContent='Code sélectionné'}
    };
    bar.append(node('span',fence||'Code'),copy);
    if(kind==='code'){
      const edit=node('button','Modifier');
      edit.type='button';
      edit.onclick=()=>{
        if(source.value&&!confirm('Remplacer le contenu de l’éditeur ?'))return;
        sourceVersion++;source.value=raw;$('code-pad').open=true;source.focus();
      };
      bar.append(edit);
    }
    tokens=0;for(const word of raw.split(/(\b(?:const|let|var|function|def|class|if|else|for|while|return|import|from|true|false|null|async|await|try|catch|public|private|void|new|int|func|package|type|struct|interface|export|yield)\b)/g)){
      if(++tokens>5000){code.textContent=raw;break}
      if(tokens%2===0)code.append(node('span',word,'keyword'));else code.append(word);
    }
    const pre=node('pre','');pre.append(code);panel.append(bar,pre);el.append(panel);
    block=[];fence=null;tokens=0;
  }
  const lines=markdown.split('\n');
  if(lines.length>1800){el.textContent=markdown;return}
  const cells=line=>line.trim().replace(/^\||\|$/g,'').split('|').map(v=>v.trim());
  for(let i=0;i<lines.length;i++){
    const line=lines[i];
    if(fence===null&&line.includes('|')&&lines[i+1]?.includes('|')){
      const labels=cells(line),rule=cells(lines[i+1]);
      if(labels.length>=2&&labels.length<=16&&labels.length===rule.length&&rule.every(v=>/^:?-{3,}:?$/.test(v))){
        const wrap=node('div','','table-wrap'),table=node('table',''),head=table.createTHead().insertRow();
        for(const label of labels)head.append(node('th',label));
        const body=table.createTBody();i++;
        while(lines[i+1]?.includes('|')&&body.rows.length<200){
          const values=cells(lines[i+1]);
          if(values.length!==labels.length)break;
          const row=body.insertRow();i++;
          for(const value of values)row.insertCell().textContent=value;
        }
        wrap.append(table);el.append(wrap);continue;
      }
    }
    const mark=line.match(/^\s*```([\w+.#-]*)\s*$/);
    if(fence!==null){if(mark&&!mark[1])codeBlock();else block.push(line);continue}
    if(mark){fence=mark[1];continue}
    const heading=/^#{1,4} /.test(line);
    const row=node(heading?'h3':'div','');
    const value=line.replace(/^#{1,4} /,'').replace(/^[-*] /,'• ');
    if(!value)row.append(document.createElement('br'));
    const parts=value.split(/(\*\*[^*]+\*\*|`[^`]+`)/g);
    if(parts.length>150)row.textContent=value;
    else parts.forEach((v,i)=>row.append(i%2?(v.startsWith('*')?node('strong',v.slice(2,-2)):node('code',v.slice(1,-1))):v));
    el.append(row);
  }
  if(fence!==null)codeBlock();
}
const turnsByKind=new Map();
function transcriptFor(category,turns,follow=true){
  turnsByKind.set(category,turns.slice(-60));
  if(category!==kind)return;
  const panel=$('transcript');panel.replaceChildren();
  for(const turn of turnsByKind.get(category)){
    const bubble=node('article','',turn.role==='user'?'question':'answer');
    bubble.append(node('small',turn.role==='user'?'Vous':'Studio'));
    const body=node('div','');
    if(turn.role==='user'||turns.length>12)body.textContent=turn.content;
    else formatAnswer(body,turn.content);
    bubble.append(body,messageActions(turn,body));panel.append(bubble);
  }
  panel.hidden=!panel.childElementCount;
  if(follow)bottom();
}

restoreChoice($('residency'),'residency');
$('residency').onchange=()=>remember('residency',$('residency').value);
function refineLibrary(){
 const term=$('library-filter').value.toLowerCase(),sort=$('library-sort').value;
 const target=$('library-results'),items=[...target.children];
 items.sort((a,b)=>sort==='popular'?b.dataset.downloads-a.dataset.downloads:sort==='name'?a.firstChild.textContent.localeCompare(b.firstChild.textContent):a.dataset.rank-b.dataset.rank);
 for(const item of items){
   item.hidden=!item.firstChild.textContent.toLowerCase().includes(term);
   target.append(item);
 }
}
$('library-filter').oninput=refineLibrary;
$('library-sort').onchange=refineLibrary;
let lastRawAnswer='';
const source=$('source-code');
let sourceVersion=0;
source.oninput=()=>{sourceVersion++};
$('source-files').onchange=async e=>{
 const files=Array.from(e.target.files);
 e.target.value='';
 if(!files.length)return;
 if(files.length>24||files.reduce((sum,f)=>sum+f.size,0)>98304){
   $('source-status').textContent='Sélectionnez au maximum 24 fichiers et 96 Kio de texte.';return;
 }
 if(source.value&&!confirm('Remplacer le contenu de l’éditeur ?'))return;
 const version=++sourceVersion;
 try{
   const sections=[];
   for(const file of files){
     const text=new TextDecoder('utf-8',{fatal:true}).decode(await file.arrayBuffer());
     if(text.includes('\0'))throw Error();
     sections.push(files.length===1?text:'--- '+file.name+' ---\n'+text);
   }
   if(sourceVersion!==version)return;
   source.value=sections.join('\n\n');
   $('source-status').textContent=files.length+' fichier(s) ouvert(s). Vérifiez le contenu avant de l’insérer.';
 }catch{if(sourceVersion===version)$('source-status').textContent='Ouvrez uniquement des fichiers texte UTF-8.'}
};
$('source-clear').onclick=()=>{sourceVersion++;source.value='';$('source-status').textContent='Éditeur vidé.'};
$('source-add').onclick=()=>{
 if(!source.value||busy()||preparing)return;
 const field=$('prompt');
 const combined=field.value+'\n\n'+source.value;
 if(new TextEncoder().encode(combined).length>131072){
   $('source-status').textContent='La demande dépasserait 128 Kio.';return;
 }
 field.value=combined;resizePrompt();updateSend();field.focus();
};
$('source-save').onclick=()=>{
 if(!source.value)return;
 const link=document.createElement('a');
 link.href=URL.createObjectURL(new Blob([source.value],{type:'text/plain'}));
 link.download='studio-code.txt';link.click();setTimeout(()=>URL.revokeObjectURL(link.href),30000);
};
const fileToggle=$('toggle-files');
settingButton(fileToggle,'file','Fichiers');
fileToggle.onclick=()=>{
  const open=$('files').hidden;
  fileToggle.setAttribute('aria-expanded',String(open));
  $('files').hidden=!open;
  if(open)$('files').scrollIntoView({block:'nearest'});
};
function showIdeas() {
  fileToggle.hidden=!textMode()||!$('files').childElementCount;
  $('files').hidden=!fileToggle.hidden&&fileToggle.getAttribute('aria-expanded')!=='true';
  if(!$('result').textContent)lastRawAnswer='';
  const empty = !$('result').textContent && !busy() && !$('files').childElementCount && $('transcript').hidden;
  $('ideas').hidden = !empty;
  $('examples').hidden=!empty;
  feed.hidden=empty;
  $('run-info').hidden=empty;
  $('save-chat').hidden=!turnsByKind.get(kind)?.length||busy();
  const question=lastQuestion();
  $('retry').hidden=busy()||!textMode()||!question||isAssistantCommand(question);
  document.body.classList.toggle('has-messages',!empty);
  $('result').classList.toggle('thinking',streaming(job)&&!$('result').textContent);
  $('result').hidden = empty;
  $('copy-result').hidden = busy() || !$('result').textContent;
}
function selectKind(k){
  if (kind !== k) {
    drafts.set(kind, $('prompt').value);
    $('recent').replaceChildren();
    if(!matchMedia('(prefers-reduced-motion: reduce)').matches)
      $('ideas').animate([{opacity:.55,transform:'translateX(10px)'},{opacity:1,transform:'none'}],{duration:165,easing:'ease-out'});
  }
  kind=k;
  $('prompt').placeholder=({texte:'Pose une question…',code:'Décris ton projet…',image:'Décris ton image…',video:'Décris ta scène…',musique:'Décris ta musique…'})[k];
  $('examples').replaceChildren();
  for (const [label, prompt] of examples[k]) {
    const button = document.createElement('button');
    button.type = 'button';
    settingButton(button,['edit','calendar','spark'][$('examples').childElementCount]||'spark',label);
    button.title = prompt;
    button.onclick = () => {
      const field = $('prompt');
      if (field.disabled) return;
      field.value += (field.value ? '\n' : '') + prompt;resizePrompt();
      controls();
      field.focus();
    };
    $('examples').append(button);
  }
  $('code-pad').hidden=k!=='code';document.body.dataset.kind=k;for(const b of document.querySelectorAll('[data-kind]'))if(b.tagName==='BUTTON'){b.classList.toggle('selected',b.dataset.kind===k);b.setAttribute('aria-pressed',String(b.dataset.kind===k))}$('heading').textContent=welcome[k][0];$('subtitle').textContent=welcome[k][1];$('text-settings').hidden=!textMode();$('media-settings').hidden=textMode();$('models').required=textMode();$('attachments').hidden=!textMode();$('attachment').value='';$('prompt').value=drafts.get(k)||'';resizePrompt();transcriptFor(k,turnsByKind.get(k)||[]);
  if(textMode()){
    restorePCChoice();
  }
  $('pc-model-filter').value='';
  showPCModels();
  $('library-results').replaceChildren();
  $('result').replaceChildren();$('files').replaceChildren();$('rate').textContent='';
  if(token)outputs();$('workflow').value='';$('trusted').checked=false;msg('');controls();renderComfySetup();renderMediaPreview(job)}
const appHeader = document.querySelector('.app-chrome');
new ResizeObserver(() => {
  document.body.style.setProperty('--header-height', appHeader.offsetHeight + 'px');
}).observe(appHeader);
for (const button of $('tabs').querySelectorAll('button')) {
  button.onclick = () => {
    if (preparing || busy() || button.dataset.kind === kind) return;
    selectKind(button.dataset.kind);
    const headingTop = document.querySelector('.workspace').getBoundingClientRect().top;
    const chromeBottom = Math.max(
      appHeader.getBoundingClientRect().bottom,
      matchMedia('(max-width: 760px)').matches ? 0 : $('tabs').getBoundingClientRect().bottom,
    );
    if (headingTop < chromeBottom) window.scrollTo(0, 0);bottom();
  };
}
$('models').onchange=()=>{if(textMode()&&$('models').value)remember('model.'+kind,$('models').value);showPCModels();controls()};$('clear').onclick=async()=>{if(preparing||busy()||resumeWorking)return;if(job.continuable&&job.kind===kind){try{await api('generate/discard',{job_id:job.id,confirmed:true});job.continuable=false;}catch(e){msg(e.message);return}}if(kind==='code')$('source-clear').click();delete threads[kind];renderRecent();transcriptFor(kind,[]);$('attachment').value='';$('prompt').value='';$('files').replaceChildren();$('media-preview').replaceChildren();$('media-preview').hidden=true;$('result').textContent='';resizePrompt();msg('');controls();window.scrollTo(0,0);$('prompt').focus({preventScroll:true})};async function refresh(){try{status=await api('status');refreshPCModels();$('engines').textContent='Ollama '+(status.ollama_error?'indisponible':'joignable')+' · ComfyUI '+(status.comfy_error?'indisponible':'joignable');$('root').textContent='Dossier : '+status.root;const setup=status.ollama_setup||{};$('engine-onboarding').hidden=!status.ollama_error&&!status.comfy_error;$('start-ollama').hidden=!status.ollama_error||!setup.can_start;$('install-ollama').hidden=!status.ollama_error||!setup.can_install;$('engine-amd-option').hidden=!status.ollama_error||!setup.can_install;$('engine-setup-message').textContent=[status.ollama_error?(setup.installed?'Ollama détecté mais non joignable.':'Ollama non détecté. Installez le moteur local.'):null,status.comfy_error?'ComfyUI non joignable. Démarrez votre installation locale pour les ateliers multimédias.':null].filter(Boolean).join(' ');controls();renderComfySetup()}catch(e){$('engines').textContent='Serveur inaccessible';msg(e.message)}}
function renderHardwareAdvice(){
 const h=hardwareProfile;
 if(h&&!engineAMDChosen&&!busy()&&!enginePlanning)$('engine-amd').checked=(h.gpus||[]).some(g=>g.vendor==='AMD'&&g.dedicated_bytes>=4294967296);
 if(!h){$('hardware-profile').textContent='Mesures indisponibles';$('model-advice').textContent='';return}
 const fmt=n=>n?(n/1073741824).toFixed(1)+' Gio':'non mesuré';
 const gpu=h.gpus?.find(g=>g.name===h.preferred_gpu)||h.gpus?.[0];
 const readings=[];
 if(Number.isFinite(h.cpu))readings.push('CPU '+h.cpu+' %');
 if(h.ram_available>0)readings.push('RAM libre '+fmt(h.ram_available));
 if(Number.isFinite(gpu?.load))readings.push('GPU '+gpu.load+' %');
 if(Number.isFinite(gpu?.used_bytes))readings.push('VRAM '+fmt(gpu.used_bytes)+' / '+fmt(gpu.dedicated_bytes));
 $('hardware').textContent=readings.join(' · ')||h.preferred_gpu||'Matériel · '+(h.logical_threads||'?')+' threads';
 $('hardware').title=[gpu?.name,'Actualisation toutes les 20 secondes lorsque la fenêtre est visible'].filter(Boolean).join(' · ');
 $('hardware-profile').textContent=[h.backend_hint,'RAM : '+fmt(h.ram_available)+' libres / '+fmt(h.ram_total),'Budget indicatif du modèle : '+fmt(h.model_budget),'Contexte conseillé : '+h.recommended_context].join(' · ');
 $('model-advice').textContent=h.text_model?'Modèles de départ conseillés : '+h.text_model+' (texte), '+h.code_model+' (code). Vérifiez la taille et la mémoire libre.':'Pas de recommandation fiable sans mesure suffisante.';
}
async function observer(){try{const v=await api('observer');const checks=v.controles||[];hardwareProfile=v.hardware||null;$('details').textContent=checks.map(x=>x.controle+' : '+x.detail+' ['+x.etat+']').join('\n');renderHardwareAdvice();controls()}catch(e){$('hardware').textContent='Mesures indisponibles';$('details').textContent=e.message;hardwareProfile=null;renderHardwareAdvice();controls()}}
function resourceControls(){
 $('resource-refresh').disabled=resourceLoading||busy();
 $('resource-model').disabled=resourceLoading||busy();
 $('resource-unload').disabled=resourceLoading||busy()||!$('resource-model').value;
 $('resource-comfy-free').disabled=resourceLoading||busy()||!resourceInfo?.comfy_idle;
}
async function refreshResources(){
 if(resourceLoading||busy())return;
 resourceLoading=true;resourceControls();
 const target=$('resource-inventory');
 const select=$('resource-model'),old=select.value;
 try{
  resourceInfo=await api('resources');
  const list=resourceInfo.loaded||[];
  const bytes=n=>Number.isFinite(n)?(n/1073741824).toFixed(2)+' Gio':'non mesurée';
  select.replaceChildren(new Option('Sélectionner un modèle',''),...list.map(m=>new Option(m.name,m.name)));
  if(list.some(m=>m.name===old))select.value=old;else if(list.length===1)select.value=list[0].name;
  target.textContent=[resourceInfo.ollama_error?'Ollama : '+resourceInfo.ollama_error:list.length?list.map(m=>m.name+' · mémoire totale moteur '+bytes(m.bytes)+' · VRAM '+bytes(m.vram_bytes)).join('\n'):'Ollama : aucun modèle local chargé',resourceInfo.comfy_error?'ComfyUI : '+resourceInfo.comfy_error:resourceInfo.comfy_idle?'ComfyUI : file inactive':'ComfyUI : tâches actives ou en attente'].join('\n');
 }catch(e){resourceInfo=null;select.replaceChildren(new Option('Inventaire indisponible',''));target.textContent=e.message}
 finally{resourceLoading=false;resourceControls()}
}
$('resource-refresh').onclick=refreshResources;
$('resource-model').onchange=resourceControls;
$('resource-unload').onclick=async()=>{
 const model=$('resource-model').value;
 if(!model||resourceLoading||busy()||!confirm('Décharger '+model+' de la mémoire ? Ses fichiers restent installés. Si un autre programme utilise Ollama, le déchargement peut être différé.'))return;
 const j=await start('resources/release',{engine:'ollama',model,confirmed:true});
 if(!j)$('resource-feedback').textContent=$('feedback').textContent;
};
$('resource-comfy-free').onclick=async()=>{
 if(!resourceInfo?.comfy_idle||busy()||resourceLoading||!confirm('Demander la libération des modèles et caches de ComfyUI ? La file doit être inactive. Les fichiers restent installés ; aucun processus ne sera arrêté.'))return;
 const j=await start('resources/release',{engine:'comfy',confirmed:true});
 if(!j)$('resource-feedback').textContent=$('feedback').textContent;
};
$('apply-hardware').onclick=()=>{if(busy()||!textMode()||!hardwareProfile?.model_budget)return;const h=hardwareProfile;$('context').value=String(h.recommended_context);$('tokens').value=String(h.recommended_tokens);$('pull-model').value=(kind==='code'?h.code_model:h.text_model)||'';msg('Réglages conseillés appliqués. Aucun téléchargement ni changement de moteur automatique.')};
$('start-ollama').onclick=async()=>{if(busy()||!status.ollama_setup?.can_start)return;if(!confirm('Démarrer le moteur Ollama déjà installé sur ce PC ? Le serveur restera actif sur la boucle locale.'))return;$('engine-start-feedback').textContent='Démarrage…';const j=await start('engine/start',{});if(!j)$('engine-start-feedback').textContent=$('feedback').textContent;};

$('engine-amd').onchange=()=>{engineAMDChosen=true};
$('install-ollama').onclick=async()=>{
 if(enginePlanning||busy()||!status.ollama_setup?.can_install||!allowNetwork())return;
 enginePlanning=true;controls();const amd=$('engine-amd').checked;
 try{
  $('engine-start-feedback').textContent='Recherche de la release Ollama officielle…';
  const p=await api('engine/install/plan',{amd});
  const size=(p.total_bytes/1e9).toFixed(2);
  if(!confirm('Installer Ollama '+p.version+' dans le dossier Claude ? '+size+' Go à télécharger'+(amd?' (complément AMD inclus)':'')+'. Prévoyez plusieurs Go supplémentaires pour l’extraction. Aucun moteur existant ni modèle ne sera remplacé.')){
   $('engine-start-feedback').textContent='Installation annulée.';return;
  }
  const j=await start('engine/install',{amd,fingerprint:p.fingerprint});if(!j)$('engine-start-feedback').textContent=$('feedback').textContent;
 }catch(e){$('engine-start-feedback').textContent=e.message}
 finally{enginePlanning=false;controls()}
};
$('cancel-engine-install').onclick=async()=>{try{await api('stop',{});$('engine-start-feedback').textContent='Annulation demandée…'}catch(e){$('engine-start-feedback').textContent=e.message}};
async function download(j,name){const a=document.createElement('a');a.href='/api/file?'+new URLSearchParams({job:j,name});a.download=name;document.body.append(a);a.click();a.remove()}function entry(parent,j,name){const line=document.createElement('div');line.className='entry';const s=document.createElement('span');s.textContent=name;const b=document.createElement('button');b.textContent='Enregistrer';b.onclick=async()=>{b.disabled=true;try{await download(j,name)}catch(e){msg(e.message)}finally{b.disabled=false}};line.append(s,b);parent.append(line)}let listVersion=0, preparing=false;
function renderRecent(){
 const rail=$('recent');
 rail.replaceChildren();
 const boxes=Array.from($('outputs').children);
 boxes.sort((a,b)=>Number(b.classList.contains('pinned'))-Number(a.classList.contains('pinned')));
 for(const box of boxes.slice(0,16)){
  const item=document.createElement('button');
  item.textContent=(box.classList.contains('pinned')?'★ ':'')+box.dataset.subject;
  item.title=item.textContent;
  if(box.dataset.thread===threads[kind])item.setAttribute('aria-current','true');
  item.onclick=()=>{
   if(busy()||!box.isConnected)return;
   $('thread-search').value='';filterHistory();
   $('history-panel').showModal();box.querySelector('button').click();
  };
  rail.append(item);
 }
 if(!boxes.length)rail.textContent='Aucune discussion';
}
function iconOnly(el,glyph,label){
 el.replaceChildren(settingIcon(glyph));el.title=label;el.setAttribute('aria-label',label);
}
iconOnly($('fold'),'panel','Masquer la barre latérale');
iconOnly($('unfold'),'panel','Afficher la barre latérale');
iconOnly($('stop'),'stop','Arrêter');
for(const [id,glyph] of Object.entries({'copy-result':'copy',retry:'refresh','save-chat':'download'})){
 const el=$(id);iconOnly(el,glyph,el.textContent);
}
for(const [id,glyph] of Object.entries({attachments:'plus','code-pad':'file','text-settings':'sliders',monitor:'gauge'}))
 $(id).querySelector('summary').prepend(settingIcon(glyph));
for(const [id,glyph] of Object.entries({clear:'compose','library-open':'layers','offline-test':'shield','history-open':'search'})){
 const el=$(id);el.title=el.textContent;el.setAttribute('aria-label',el.textContent);el.prepend(settingIcon(glyph));
}
$('settings').append(document.createTextNode('Paramètres'));
$('settings').title='Paramètres';
$('history-open').title='Rechercher une discussion (Ctrl K)';
$('clear').title='Nouvelle discussion (Ctrl Maj O)';
$('clear').setAttribute('aria-keyshortcuts','Control+Shift+O Meta+Shift+O');
// Keep the toolbar in place while the user edits options. Constrain the
// sheet to the space between the composer and the sticky navigation.
const writer=document.querySelector('.writer');
function fitSheet(){
 const sheet=writer.querySelector('details[open] .tool-sheet');
 if(!sheet)return;
 const rect=writer.getBoundingClientRect();
 const mobile=matchMedia('(max-width:760px)').matches;
 const above=rect.top-(mobile?appHeader:$('tabs')).getBoundingClientRect().bottom-16;
 const below=(mobile?$('tabs').getBoundingClientRect().top:innerHeight)-rect.bottom-16;
 sheet.classList.toggle('below',above<210&&below>above);
 sheet.classList.toggle('compact',Math.max(above,below)<160);
 sheet.style.maxHeight=Math.max(160,above<210&&below>above?below:above)+'px';
}
for(const tool of writer.querySelectorAll('details')){
 tool.addEventListener('toggle',()=>{
  if(!tool.open)return;
  for(const other of writer.querySelectorAll('details[open]'))if(other!==tool)other.open=false;
  fitSheet();
 });
}
window.addEventListener('resize',fitSheet);
window.addEventListener('scroll',fitSheet,{passive:true});
new ResizeObserver(fitSheet).observe(writer);
const monitor=$('monitor');
document.addEventListener('click',event=>{
 if(!monitor.contains(event.target))monitor.open=false;
 for(const d of document.querySelectorAll('.tools details[open]'))
  if(!d.contains(event.target))d.open=false;
});
document.addEventListener('keydown',event=>{
 if(event.key!=='Escape'||document.querySelector('dialog[open]'))return;
 const open=document.querySelector('#monitor[open],.tools details[open]');
 if(open){open.open=false;open.querySelector('summary').focus()}
});
const wide=matchMedia('(min-width:1080px)');
function placeTools(){
 const tools=document.querySelector('.chat-tools');
 const expanded=wide.matches&&preference('rail','open')!=='closed';
 document.body.classList.toggle('rail-open',expanded);
 if(expanded){
  $('shortcuts').append($('clear'),$('history-open'),$('library-open'),$('offline-test'));
  $('rail').append($('settings'));
 }else{
  tools.append($('library-open'),$('offline-test'),$('clear'));
  document.querySelector('header').append($('history-open'),$('settings'));
 }
 tools.hidden=expanded;
 $('unfold').hidden=!wide.matches||expanded;
}
$('fold').onclick=()=>{savePreference('rail','closed');placeTools();$('unfold').focus()};
$('unfold').onclick=()=>{savePreference('rail','open');placeTools();$('fold').focus()};
wide.addEventListener('change',placeTools);placeTools();
const sections=[...document.querySelectorAll('#dialog .settings-section')];
const settingsFilter=$('settings-filter');
const settingTerms=value=>value.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase().trim();
const settingsEntries=sections.map((section,index)=>{
 const title=section.querySelector('h3');
 const label=title.textContent.trim();
 $('jump-settings').add(new Option(label,String(index)));
 const link=document.createElement('button');
 link.type='button';
 link.dataset.tone=section.dataset.tone;
 settingButton(link,title.querySelector('svg')?.dataset.glyph||'settings',label);
 link.onclick=()=>goToSetting(index);
 $('settings-links').append(link);
 // Index the static labels, excluding personal notes and loaded model names.
 const terms=settingTerms(section.textContent);
 return {link,section,terms};
});
function goToSetting(index){
 const {section}=settingsEntries[index];
 section.tabIndex=-1;
 section.focus({preventScroll:true});
 section.scrollIntoView({block:'start'});
}
function filterSettings(){
 const words=settingTerms(settingsFilter.value).split(/\s+/);
 const searching=!!words[0];
 for(const {link,section,terms} of settingsEntries){
  link.hidden=section.hidden=!words.every(word=>terms.includes(word));
 }
 $('settings-empty').hidden=settingsEntries.some(entry=>!entry.section.hidden);
 $('dialog').querySelector('.settings-identity').hidden=searching;
 $('dialog').scrollTop=0;
}
settingsFilter.oninput=filterSettings;
settingsFilter.onkeydown=event=>{
 if(event.key==='Enter'){
  event.preventDefault();
  const first=settingsEntries.findIndex(entry=>!entry.section.hidden);
  if(first>=0)goToSetting(first);
 }else if(event.key==='Escape'&&settingsFilter.value){
  event.preventDefault();settingsFilter.value='';filterSettings();
 }
};
$('dialog').addEventListener('close',()=>{settingsFilter.value='';filterSettings()});
$('jump-settings').onchange=e=>{
 if(!e.target.value)return;
 settingsFilter.value='';filterSettings();
 goToSetting(Number(e.target.value));
 e.target.value='';
};
document.addEventListener('keydown',e=>{
 if(!(e.ctrlKey||e.metaKey)||e.altKey||e.repeat||document.querySelector('dialog[open]'))return;
 if(e.shiftKey){
  if(e.key.toLowerCase()==='o'){
   e.preventDefault();
   const draft=$('prompt').value||$('attachment').files.length||(kind==='code'&&source.value);
   if(!draft||confirm('Effacer le brouillon pour commencer une nouvelle discussion ?'))$('clear').click();
  }
  return;
 }
 const target=e.key.toLowerCase()==='k'?'history-open':e.key===','?'settings':null;
 if(target){e.preventDefault();$(target).click()}
});
async function outputs(){
 const version=++listVersion, category=kind;
 try {
  const [rows, files]=await Promise.all([api('history'),api('outputs')]);
  if(version!==listVersion)return;
  const target=$('outputs');target.replaceChildren();
  $('history-title').textContent='Historique · '+document.querySelector('#tabs [data-kind="'+category+'"]').textContent.trim();
  const groups=new Map(),assets=new Map();for(const f of files){if(!assets.has(f.job))assets.set(f.job,[]);assets.get(f.job).push(f)}
  for(const row of rows.filter(r=>r.kind===category).reverse()){
   if(!groups.has(row.thread))groups.set(row.thread,[]);
   groups.get(row.thread).push(row);
  }
  if(!groups.size)target.textContent='Aucune création dans cet atelier.';
  for(const [thread,turns] of groups){
   const box=document.createElement('details'),title=document.createElement('summary');
   title.textContent=new Date(turns[0].date).toLocaleString('fr-FR')+' · '+turns.at(-1).prompt.slice(0,75);
   box.dataset.thread=thread;box.dataset.subject=turns.at(-1).prompt.slice(0,75);box.append(title);
   const resume=document.createElement('button');resume.textContent='Ouvrir et reprendre';
   resume.onclick=async()=>{if(busy())return;try{
    const messages=[];
    const isChat=textMode();
    for(const row of turns.slice(0,30).reverse()){
      if(version!==listVersion||busy()||!$('history-panel').open)return;
      if(isChat&&(assets.get(row.id)||[]).some(f=>f.name==='conversation.json')){
        const result=await api('file?'+new URLSearchParams({job:row.id,name:'conversation.json'}));
        messages.push(...result.messages.filter(m=>['user','assistant'].includes(m.role)).slice(-2));
      }else messages.push({role:'user',content:row.prompt});
    }
    if(version!==listVersion||busy()||!$('history-panel').open)return;
    $('history-panel').close();
    threads[category]=thread;renderRecent();
    transcriptFor(category,messages);
    $('attachment').value='';$('files').replaceChildren();$('result').replaceChildren();
    $('media-preview').replaceChildren();$('media-preview').hidden=true;
    msg(turns.length>30?'30 derniers échanges affichés.':'Discussion ouverte.');
    controls();bottom();$('prompt').focus();
   }catch(e){msg(e.message)}};
   const remove=document.createElement('button');remove.textContent='Supprimer définitivement';
   remove.onclick=async()=>{if(busy()||!confirm('Supprimer cette discussion et toutes ses créations du Studio ?'))return;
    try{await api('history/delete',{thread});remember('pin.'+thread,null);if(threads[category]===thread){delete threads[category];transcriptFor(category,[]);$('result').replaceChildren();$('files').replaceChildren();$('media-preview').replaceChildren()}render(await api('job'));await outputs()}catch(e){msg(e.message)}};
   box.append(resume);addPin(box,thread,turns);box.append(remove);
   for(const row of turns)for(const f of (assets.get(row.id)||[]))entry(box,row.id,f.name);
   target.append(box);
  }
  filterHistory();renderRecent();
 }catch(e){if(version===listVersion)$('outputs').textContent=e.message}
}
function render(j){const follow=atEnd(),readingY=feed.scrollTop;const changed=j.id!==job.id||j.state!==job.state||JSON.stringify(j.files)!==JSON.stringify(job.files);job=j;if(j.kind==='gguf'){renderGGUF(j,changed);controls();return}if(j.kind==='resources'){if(changed||busy())$('resource-feedback').textContent=[j.text,j.error].filter(Boolean).join(' — ')||'Libération mémoire…';controls();if(changed&&!busy()){refreshResources();observer()}return;}const labels={running:'En cours',stopping:'Arrêt demandé',done:'Terminé',error:'Erreur',stopped:'Attente arrêtée'};$('state').textContent=labels[j.state]||'Prêt';if(changed||busy()){

 const answer=[j.text,j.error].filter(Boolean).join('\n\n');
 if(j.state==='done'&&['texte','code'].includes(j.kind))formatAnswer($('result'),answer);
 else if(changed||answer!==lastRawAnswer)$('result').textContent=answer;
 lastRawAnswer=answer;if(follow)bottom();
}$('rate').textContent=j.progress||(j.rate?j.rate.toFixed(1)+' tokens/s mesurés':'');if(changed){fileToggle.setAttribute('aria-expanded','false');$('files').replaceChildren();for(const f of j.files||[])entry($('files'),j.id,f);renderMediaPreview(j)}if(['backup','benchmark','restore'].includes(j.kind))$('maintenance').textContent=[labels[j.state],j.text,j.error].filter(Boolean).join('\n');if(changed&&j.kind==='backup'&&!busy())backupList();if(j.kind==='update'&&(changed||busy())){if(j.state==='error'){updateError=j.error||'Mise à jour interrompue';$('update-download').hidden=!updateOffer?.available;}updateMessage([j.text,j.error].filter(Boolean).join(' — '));if(changed&&!busy())updateVersion()}if(['engine','engine-install'].includes(j.kind)&&(changed||busy())){$('engine-start-feedback').textContent=[j.text,j.progress,j.error].filter(Boolean).join(' — ')||'Préparation…';if(changed&&!busy())refresh()}if(changed&&j.kind==='pull'&&!busy()){refresh();if(j.state==='error'||j.state==='stopped')networkNotice(j.error||'Téléchargement interrompu.');else networkNotice(j.text)}if(pending&&j.id===pending.id&&!busy()){
 $('waiting-question').hidden=true;$('waiting-question').textContent='';
 if(j.state!=='done'&&!$('prompt').value){$('prompt').value=pending.prompt||'';resizePrompt()}
 if(j.state==='done'){threads[j.kind]=pending.thread||j.id;if(kind===j.kind){$('attachment').value='';transcriptFor(j.kind,[...(turnsByKind.get(j.kind)||[]),{role:'user',content:pending.prompt}],follow);
 if(textMode())turnsByKind.get(j.kind).push({role:'assistant',content:j.text||''})}}pending=null;if(follow)bottom();else feed.scrollTop=readingY;outputs();loadAssistant()}controls()}
let polling=false;
const streaming=j=>j.state==='running'&&['texte','code'].includes(j.kind)&&!!j.id;
function schedulePoll(delay){
 clearTimeout(timer);
 if(!document.hidden)timer=setTimeout(poll,delay);
}
document.addEventListener('visibilitychange',()=>schedulePoll(0));

// The cursor counts UTF-8 bytes, not UTF-16 characters. Keep one text node
// while streaming and format the authoritative full reply on completion.
function appendDelta(previous,next){
 if(next.id!==previous.id||next.from!==previous.streamBytes||next.next<next.from){
  delete previous.streamBytes;
  return;
 }
 if(!next.delta)return;
 const follow=atEnd(),target=$('result');
 if(target.classList.contains('thinking'))target.classList.remove('thinking');
 if(target.childNodes.length===1&&target.firstChild.nodeType===Node.TEXT_NODE)
  target.firstChild.appendData(next.delta);
 else target.append(document.createTextNode(next.delta));
 previous.streamBytes=next.next;
 if(follow)bottom();
}
async function poll(){
 if(polling||document.hidden)return;
 polling=true;
 let failed=false;
 try{
  const previous=job,before=job.state;
  let path='job';
  if(streaming(previous)){
   previous.streamBytes??=new TextEncoder().encode(previous.text||'').length;
   path+='?stream='+encodeURIComponent(previous.id)+'&from='+previous.streamBytes;
  }
  const next=await api(path);
  if(job!==previous)return;
  if(streaming(previous)&&typeof next.delta==='string'){
   appendDelta(previous,next);
   return;
  }
  if(!busy()&&next.id===job.id&&next.state===job.state&&next.continuable===job.continuable)return;
  render(next);
  if(['comfy-start','comfy-install'].includes(job.kind)){
   if(busy()||before!==job.state)$('comfy-feedback').textContent=[job.text,job.progress,job.error].filter(Boolean).join(' — ');
   if((before==='running'||before==='stopping')&&!busy())await refresh();
   renderComfySetup();
  }
 }catch(e){failed=true;msg(e.message)}
 finally{
  polling=false;
  schedulePoll(failed?1500:streaming(job)?80:busy()?800:3500);
 }
}
async function start(path,body){try{msg('');const j=await api(path,body);render(j);if(streaming(j))schedulePoll(0);return j}catch(e){msg(e.message);if(path!=='generate')$('maintenance').textContent=e.message}}
$('generate-form').onsubmit=async e=>{e.preventDefault();if(busy()||preparing)return;preparing=true;syncWorkshopButtons();try{const p=$('prompt').value,q={kind,prompt:p,residency:Number($('residency').value),model:textMode()?$('models').value:'',context:Number($('context').value),tokens:Number($('tokens').value),trusted:$('trusted').checked,thread:threads[kind]||''};if(textMode()&&isAssistantCommand(p)){const j=await start('assistant/command',{kind,prompt:p,thread:q.thread});submitted(j,p,q);return}if(textMode()){try{await attachFiles(q)}catch(err){msg(err.message);return}}if(!textMode()){if(kind==='musique'&&$('image-preset-mode').checked&&$('music-style').value)q.prompt=$('music-style').value+' · '+q.prompt;try{q.workflow=await selectedMediaWorkflow(q)}catch(e){msg(e.message);return}}const j=await start('generate',q);submitted(j,p,q)}finally{preparing=false;syncWorkshopButtons()}};$('continue-response').onclick=async()=>{
 if(busy()||preparing||resumeWorking||job.state!=='stopped'||!job.continuable||job.kind!==kind)return;
 if(!confirm('Continuer la réponse avec la demande et le modèle d’origine ? Une nouvelle inférence locale reprend le texte déjà obtenu ; ce n’est pas une restauration exacte du calcul.'))return;
 resumeWorking=true;preparing=true;controls();
 try{
  const j=await start('generate/continue',{job_id:job.id,confirmed:true});
  if(j)pending={id:j.id,prompt:j.prompt,thread:j.thread};
 }finally{resumeWorking=false;preparing=false;controls()}
};
$('stop').onclick=async()=>{try{await api('stop',{});msg('Arrêt demandé. Le moteur externe peut encore travailler.')}catch(e){msg(e.message)}};$('refresh').onclick=refresh;$('outputs-refresh').onclick=outputs;async function backupList(){try{const rows=await api('backups');const el=$('backup-list'),old=el.value;el.replaceChildren(new Option('Sélectionner une archive',''));for(const name of rows)el.append(new Option(name,name));if(rows.includes(old))el.value=old;controls()}catch(e){$('maintenance').textContent=e.message}}$('backup-list').onchange=controls;$('restore').onclick=()=>{const name=$('backup-list').value;if(name&&confirm('Restaurer dans un nouveau dossier sans écraser les données ?'))start('restore',{name})};$('settings').onclick=()=>{$('dialog').showModal();backupList();updateVersion();loadAssistant()};$('close').onclick=()=>$('dialog').close();$('diag-refresh').onclick=observer;$('benchmark').onclick=()=>{if(confirm('Lancer un benchmark réel avec un modèle local installé ?'))start('benchmark',{})};$('backup').onclick=()=>{if(confirm('Sauvegarder data/ dans une archive vérifiée ?'))start('backup',{})};$('search-form').onsubmit=async e=>{e.preventDefault();if(!allowNetwork())return;const target=$('library-results'),category=kind;target.textContent='Recherche…';try{const rows=await api('library?'+new URLSearchParams({kind,q:$('search').value}));if(category!==kind)return;networkNotice('Hugging Face joignable.');target.replaceChildren();if(!rows.length)target.textContent='Aucun résultat.';for(const m of rows){if(!/^[\w.-]+\/[\w.-]+$/.test(m.id))continue;const line=document.createElement('div');line.className='entry';const a=document.createElement('a');a.href='https://huggingface.co/'+m.id;a.target='_blank';a.rel='noopener noreferrer';a.textContent=m.id;a.onclick=async e=>{e.preventDefault();if(!allowNetwork())return;const tab=window.open('about:blank','_blank');if(tab)tab.opener=null;try{await api('connectivity');networkNotice('Hugging Face joignable.');if(tab)tab.location.href=a.href;else window.location.assign(a.href)}catch(err){if(tab)tab.close();networkNotice(err.message)}};const s=document.createElement('span');s.className='hint';s.textContent=Number(m.downloads||0).toLocaleString('fr-FR')+' téléchargements';line.dataset.rank=target.childElementCount;line.dataset.downloads=m.downloads||0;line.append(a,s);target.append(line)}refineLibrary()}catch(e){target.textContent='Recherche indisponible : '+e.message;networkNotice(e.message)}};
const offlineText='Vous êtes hors ligne. Connectez-vous à Internet pour télécharger des modèles. Les modèles déjà installés restent utilisables.';function networkNotice(t){$('network-message').textContent=t;if(t==='Hugging Face joignable.')$('network').textContent='Hugging Face : accessible';else if(navigator.onLine!==false&&/Internet indisponible|service inaccessible|Hugging Face indisponible/.test(t))$('network').textContent='Internet : accès non confirmé'}function updateNetwork(){const offline=navigator.onLine===false;$('network').textContent=offline?'Hors ligne':'Internet : non vérifié';$('network').dataset.offline=String(offline);if(offline)networkNotice(offlineText);else networkNotice('Connexion réseau détectée. L’accès Internet sera vérifié à la demande.')}function allowNetwork(){if(navigator.onLine===false){updateNetwork();return false}return true}window.addEventListener('online',updateNetwork);window.addEventListener('offline',updateNetwork);$('pull-form').onsubmit=async e=>{e.preventDefault();if(!allowNetwork()||busy())return;const model=$('pull-model').value.trim();if(!model)return;if(!confirm('Télécharger '+model+' via Ollama ? Le modèle peut occuper plusieurs Go.'))return;networkNotice('Vérification du registre Ollama…');const j=await start('pull',{model});if(!j)networkNotice($('feedback').textContent)};updateNetwork();(async()=>{controls();try{token=(await api('session')).token;selectKind('texte');await Promise.all([refresh(),outputs(),updateVersion(),loadAssistant()]);observer();poll();autoCheck();setInterval(()=>{if(!document.hidden){if(!busy())refresh();observer()}},20000)}catch(e){msg('Démarrage impossible : '+e.message)}})();

let loadingCheckpoints=false,comfyPlanning=false,comfyGPUChosen=false;
function renderComfySetup(){
 const setup=status.comfy_setup||{},ready=!!status.comfy_stats&&!status.comfy_error;
 $('comfy-local-setup').hidden=ready;
 $('comfy-start-options').hidden=!setup.can_start;
 $('comfy-install-options').hidden=!setup.can_install&&!(busy()&&job.kind==='comfy-install');
 const gpu=$('comfy-install-gpu');
 if(!comfyGPUChosen&&!comfyPlanning&&!busy()&&hardwareProfile){
  const best=(hardwareProfile.gpus||[]).find(g=>g.name===hardwareProfile.preferred_gpu);
  const vendor=best?.vendor?.toLowerCase();
  if(['amd','nvidia','intel'].includes(vendor))gpu.value=vendor;
 }
 gpu.disabled=busy()||comfyPlanning;
 $('comfy-install').disabled=busy()||comfyPlanning||!setup.can_install||!gpu.value;
 $('comfy-install-cancel').hidden=!(busy()&&job.kind==='comfy-install');
 $('comfy-install-cancel').disabled=job.state==='stopping';
 $('comfy-local-message').textContent=setup.can_start?'Installation ComfyUI détectée.':(setup.install_hint||'ComfyUI non joignable. Préparez une installation locale compatible.');
 const select=$('comfy-layout'),previous=select.value,installs=setup.installs||[];
 if(JSON.stringify([...select.options].map(o=>o.value))!==JSON.stringify(installs.map(i=>i.id))){
  select.replaceChildren(...installs.map(i=>new Option(i.label,i.id)));
  if(installs.some(i=>i.id===previous))select.value=previous;
 }
 for(const id of ['comfy-layout','comfy-cpu','comfy-custom-nodes'])$(id).disabled=busy();
 $('comfy-start').disabled=busy()||!setup.can_start||!select.value;
 const preset=!textMode()&&$('image-preset-mode').checked;
 $('image-preset-toggle').hidden=textMode();
 $('image-preset-controls').hidden=!(preset&&kind==='image');
 $('video-preset-controls').hidden=!(preset&&kind==='video');
 $('music-preset-controls').hidden=!(preset&&kind==='musique');
 $('workflow-file-controls').hidden=preset;
 for(const id of ['video-model','video-clip','video-vae','video-size','video-seconds','music-model','music-seconds','music-lyrics'])$(id).disabled=busy();
 for(const id of ['video-detect','music-detect'])$(id).disabled=busy()||!ready||loadingCheckpoints;
 $('image-preset-mode').disabled=busy();
 $('image-checkpoints-refresh').disabled=busy()||!ready||loadingCheckpoints;
 $('image-checkpoint').disabled=busy()||loadingCheckpoints;
 $('image-size').disabled=busy();
}
$('image-preset-mode').onchange=renderComfySetup;
$('comfy-layout').onchange=renderComfySetup;
$('comfy-install-gpu').onchange=()=>{comfyGPUChosen=true;renderComfySetup()};
$('comfy-install').onclick=async()=>{
 if(busy()||comfyPlanning||!status.comfy_setup?.can_install||!allowNetwork())return;
 const gpu=$('comfy-install-gpu').value;if(!gpu)return;
 comfyPlanning=true;renderComfySetup();
 const feedback=$('comfy-feedback');
 try{
  feedback.textContent='Recherche du paquet officiel ComfyUI…';
  const p=await api('comfy/install/plan',{gpu});
  const size=p.platform==='linux'?'Code officiel '+p.commit.slice(0,12)+' et dépendances Python depuis PyPI / '+p.index+'. Taille totale non déterminable avant résolution ; plusieurs Go possibles. Dossier incomplet conservé en cas d’échec.':(p.total_bytes/1e9).toFixed(2)+' Go à télécharger. Prévoyez de la place supplémentaire pour l’extraction.';
  if(!confirm('Installer ComfyUI '+p.version+' ('+gpu.toUpperCase()+') ? '+size+' Aucun modèle ne sera installé ni aucun moteur existant remplacé.')){
   feedback.textContent='Installation annulée.';return;
  }
  const j=await start('comfy/install',{gpu,fingerprint:p.fingerprint});
  if(j)feedback.textContent=j.text||'Préparation…';else feedback.textContent=$('feedback').textContent;
 }catch(e){feedback.textContent=e.message}
 finally{comfyPlanning=false;renderComfySetup()}
};
$('comfy-install-cancel').onclick=async()=>{try{await api('stop',{});$('comfy-feedback').textContent='Annulation demandée…'}catch(e){$('comfy-feedback').textContent=e.message}};

document.querySelectorAll('button[data-kind]').forEach(b=>b.addEventListener('click',renderComfySetup));
$('comfy-start').onclick=async()=>{
 if(busy()||!status.comfy_setup?.can_start)return;
 const q={layout:$('comfy-layout').value,cpu:$('comfy-cpu').checked,custom_nodes:$('comfy-custom-nodes').checked};
 if(!q.layout||!confirm('Démarrer cette installation ComfyUI locale de confiance ? '+(q.custom_nodes?'Les nœuds personnalisés peuvent exécuter du code tiers. ':'Les nœuds personnalisés sont désactivés. ')+'Le moteur restera actif sur la boucle locale.'))return;
 $('comfy-feedback').textContent='Démarrage…';
 const j=await start('comfy/start',q);
 if(j)$('comfy-feedback').textContent=j.text||'Démarrage…';else $('comfy-feedback').textContent=$('feedback').textContent;
 renderComfySetup();
};
$('image-checkpoints-refresh').onclick=async()=>{
 if(busy()||loadingCheckpoints||status.comfy_error)return;
 loadingCheckpoints=true;renderComfySetup();
 const select=$('image-checkpoint'),old=select.value;
 try{
  const names=(await api('comfy/checkpoints')).filter(n=>!/(ace[_ -]?step|stable[_ -]?audio)/i.test(n));
  select.replaceChildren(new Option('Sélectionner un checkpoint',''),...names.map(n=>new Option(n,n)));
  if(names.includes(old))select.value=old;else if(names.length===1)select.value=names[0];restoreChoice(select,'image-checkpoint');
  $('image-preset-feedback').textContent=names.length?names.length+' checkpoint(s) safetensors détecté(s).':'Aucun checkpoint safetensors local détecté.';
 }catch(e){select.replaceChildren(new Option('Inventaire indisponible',''));$('image-preset-feedback').textContent=e.message}
 finally{loadingCheckpoints=false;renderComfySetup()}
};
function fillPresetSelect(id,names){
 const el=$(id),old=el.value;
 el.replaceChildren(new Option(names.length?'Sélectionner un modèle':'Non détecté',''),...names.map(n=>new Option(n,n)));
 if(names.includes(old))el.value=old;else if(names.length===1)el.value=names[0];restoreChoice(el,id);
}
async function detectMediaModels(category){
 if(busy()||loadingCheckpoints||status.comfy_error)return;
 loadingCheckpoints=true;renderComfySetup();
 const video=category==='video',prefix=video?'video':'music';
 const feedback=$(prefix+'-preset-feedback');
 feedback.textContent='Vérification des modèles et des nœuds locaux dans ComfyUI…';
 try{
  const inv=await api('comfy/media-inventory?'+new URLSearchParams({kind:category}));
  fillPresetSelect(prefix+'-model',inv.model||[]);
  if(video){fillPresetSelect('video-clip',inv.clip||[]);fillPresetSelect('video-vae',inv.vae||[])}
  feedback.textContent=inv.missing?.length?'Fichiers manquants : '+inv.missing.join(' ; '):'Tous les fichiers attendus sont détectés. Vérifiez la compatibilité du moteur.';
 }catch(e){fillPresetSelect(prefix+'-model',[]);if(video){fillPresetSelect('video-clip',[]);fillPresetSelect('video-vae',[])}feedback.textContent=e.message}
 finally{loadingCheckpoints=false;renderComfySetup()}
}
$('video-detect').onclick=()=>detectMediaModels('video');
$('music-detect').onclick=()=>detectMediaModels('musique');
async function selectedMediaWorkflow(q){
 if(!q.trusted)throw Error('Confirmez que le workflow, les modèles et les nœuds sont fiables.');
 if($('image-preset-mode').checked){
  if(q.kind==='image'){
   const checkpoint=$('image-checkpoint').value;
   if(!checkpoint)throw Error('Détectez et choisissez un checkpoint compatible.');
   return api('comfy/image-workflow',{checkpoint,shape:$('image-shape').value,size:Number($('image-size').value)});
  }
  let params;
  if(q.kind==='video'){
   params={fps:Number($('video-fps').value),model:$('video-model').value,clip:$('video-clip').value,vae:$('video-vae').value,size:Number($('video-size').value),seconds:Number($('video-seconds').value)};
   if(!params.model||!params.clip||!params.vae)throw Error('Détectez les trois fichiers Wan 2.1 nécessaires.');
  }else if(q.kind==='musique'){
   params={model:$('music-model').value,seconds:Number($('music-seconds').value),lyrics:$('music-lyrics').value};
   if(!params.model)throw Error('Détectez et sélectionnez le modèle ACE-Step.');
  }else throw Error('Atelier inconnu.');
  return api('comfy/media-workflow?'+new URLSearchParams({kind:q.kind}),params);
 }
 const file=$('workflow').files[0];
 if(!file||file.size>3*1024*1024)throw Error('Sélectionnez un workflow API JSON de moins de 3 Mio.');
 try{return JSON.parse(await file.text())}catch{throw Error('JSON invalide.')}
}
function renderMediaPreview(j){
 const holder=$('media-preview');
 const name=(j.files||[]).find(n=>/\.(png|jpe?g|webp|gif|mp4|webm|wav|mp3|flac|ogg|m4a)$/i.test(n));
 const visible=j.state==='done'&&j.kind===kind&&!!name;
 if(!visible){holder.replaceChildren();holder.hidden=true;return}
 const src='/api/file?'+new URLSearchParams({job:j.id,name,inline:'1'});
 if(holder.firstElementChild?.getAttribute('src')===src){holder.hidden=false;return}
 const el=document.createElement(/\.(png|jpe?g|webp|gif)$/i.test(name)?'img':/\.(mp4|webm)$/i.test(name)?'video':'audio');
 if(el.tagName==='IMG'){el.alt='Création locale';el.loading='lazy'}else{el.controls=true;el.preload='metadata'}
 el.src=src;holder.replaceChildren(el);holder.hidden=false;
}
renderComfySetup();

async function attachFiles(q){
 let imageBytes=0;
 for(const file of Array.from($('attachment').files)){
  if(['image/jpeg','image/png','image/webp'].includes(file.type)){
   imageBytes+=file.size;if(imageBytes>2*1024*1024)throw Error('Les images dépassent 2 Mio au total.');
   const encoded=await new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(reader.result.split(',')[1]);reader.onerror=()=>reject(Error('Image illisible'));reader.readAsDataURL(file)});
   (q.images??=[]).push(encoded);
  }else{
   if(file.size>32*1024*1024)throw Error('Fichier supérieur à 32 Mio.');
   const r=await fetch('/api/attachment?'+new URLSearchParams({name:file.name}),{method:'POST',headers:{'X-Studio-Token':token},body:file});
   const v=await r.json();if(!r.ok)throw Error(v.error);
   q.prompt+='\n\n'+file.name+'\n'+v.text;
  }
 }
}
$('offline-test').onclick=async()=>{
 if(busy()||preparing)return;
 preparing=true;syncWorkshopButtons();
 try{
  const prompts={image:'Un paysage de montagne au lever du soleil',video:'A gentle camera movement over a mountain landscape',musique:'Soft instrumental piano melody'};
  const q={kind,model:textMode()?$('models').value:'',prompt:prompts[kind]||'Réponds simplement OK.',tokens:64,context:2048,trusted:$('trusted').checked};
  if(!textMode())q.workflow=await selectedMediaWorkflow(q);
  const j=await start('generate',q);if(j)pending={id:j.id,prompt:q.prompt};
 }catch(e){msg(e.message)}finally{preparing=false;syncWorkshopButtons()}
};
