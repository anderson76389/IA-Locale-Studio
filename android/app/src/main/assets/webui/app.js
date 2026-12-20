'use strict';
const $=id=>document.getElementById(id);
let token='',kind='Texte',lastId='',lastState='',timer=null,working=false,mediaURL='';
const chats={};
try{
 const fragment=location.hash.slice(1);
 if(/^[a-f0-9]{64}$/.test(fragment)){sessionStorage.setItem('claude-session',fragment);history.replaceState(null,'','/')}
 token=sessionStorage.getItem('claude-session')||'';
 document.documentElement.dataset.theme=localStorage.getItem('claude-web-theme')||'dark';
 $('theme').value=document.documentElement.dataset.theme;
}catch{}
$('theme').onchange=()=>{document.documentElement.dataset.theme=$('theme').value;try{localStorage.setItem('claude-web-theme',$('theme').value)}catch{}};
async function request(path,data){
 const r=await fetch('/api/'+path,{method:data===undefined?'GET':'POST',headers:{'X-Claude-Token':token,...(data===undefined?{}:{'Content-Type':'application/json'})},...(data===undefined?{}:{body:JSON.stringify(data)})});
 const body=await r.json();if(!r.ok||body.error)throw Error(body.error||'HTTP '+r.status);return body;
}
for(const id of ['reading','still']){
 const el=$(id);
 try{
  const value=localStorage.getItem('claude-web-'+id);
  if(id==='still')el.checked=value==='true';
  else if(['normal','small','large'].includes(value))el.value=value;
 }catch{}
 el.onchange=()=>{
  const value=id==='still'?String(el.checked):el.value;
  document.documentElement.dataset[id]=value;
  try{localStorage.setItem('claude-web-'+id,value)}catch{}
 };
 el.onchange();
}
document.addEventListener('keydown',e=>{if(e.key==='Escape')$('preferences').open=false});
document.addEventListener('click',e=>{if(!$('preferences').contains(e.target))$('preferences').open=false});
const drafts={};
const ideas={
 Texte:['Comment puis-je t’aider ?','Rédiger un e-mail','Résumer un texte'],
 Code:['Qu’allons-nous coder ?','Créer une fonction Python','Expliquer une erreur'],
 Image:['Imagine ton illustration','Un lac au crépuscule','Une forêt enneigée'],
 Vidéo:['Crée une scène animée','Un soleil qui se lève','Des nuages en mouvement'],
 Musique:['Compose une mélodie','Piano et cordes','Jazz instrumental']
};
const paths={
 Modifier:'M4 20l1-5L17 3l4 4L9 19z M14 6l4 4',
 Copier:'M9 8h10q2 0 2 2v9q0 2-2 2H10q-2 0-2-2V10q0-2 1-2z M4 16q-1 0-1-2V5q0-2 2-2h10q1 0 1 1',
 Régénérer:'M20 5v6h-6 M20 11a8 8 0 1 0-1 5',
 Réglages:'M3 7h3m5 0h10M3 17h10m5 0h3 M11 7a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0 M18 17a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0',
 Arrêter:'M6 6h12v12H6z',
 'Nouvelle discussion':'M11 4H6Q3 4 3 7v11q0 3 3 3h11q3 0 3-3v-5M9 15l1-4 8-8 3 3-8 8z',
 Copié:'M4 12l5 5L20 6'
};
function icon(button,label){
 const ns='http://www.w3.org/2000/svg';
 const svg=document.createElementNS(ns,'svg'),path=document.createElementNS(ns,'path');
 svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');
 path.setAttribute('d',paths[label]);svg.append(path);
 button.title=label;button.setAttribute('aria-label',label);button.replaceChildren(svg);
}
for(const button of [$('fresh'),$('stop'),$('preferences').querySelector('summary')])icon(button,button.textContent);
// Keep the labels accessible even on narrow screens with compact controls.
const workshopPaths={
 Texte:'M4 4h16v13H9l-5 4z M8 9h8 M8 13h5',
 Code:'M7 6l-5 6 5 6 M17 6l5 6-5 6 M14 4l-4 16',
 Image:'M3 4h18v16H3z M3 18l6-6 4 4 4-5 4 4 M10 8a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0',
 Vidéo:'M3 5h13v14H3z M16 10l5-3v10l-5-3',
 Musique:'M9 18V5l11-2v12 M9 18a3 2.5 0 1 1-6 0 3 2.5 0 1 1 6 0 M20 15a3 2.5 0 1 1-6 0 3 2.5 0 1 1 6 0'
};
for(const button of document.querySelectorAll('nav button[data-kind]')){
 const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');
 const path=document.createElementNS(svg.namespaceURI,'path');
 svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');
 path.setAttribute('d',workshopPaths[button.dataset.kind]);svg.append(path);button.prepend(svg);
}
function action(text,fn){
 const b=document.createElement('button');b.type='button';b.textContent=text;b.onclick=fn;
 if(Object.hasOwn(paths,text))icon(b,text);
 return b
}
let connected=false;
function syncPrompt(){
 const field=$('prompt');
 $('send').disabled=!connected||working||!field.value.trim();
 if(!CSS.supports('field-sizing','content')){
  field.style.height='auto';
  field.style.height=Math.min(180,field.scrollHeight)+'px';
 }
}
$('prompt').addEventListener('input',syncPrompt);
function edit(q){
 if(working||($('prompt').value&&!confirm('Remplacer le brouillon ?')))return;
 $('prompt').value=q;syncPrompt();$('prompt').focus();
}
const messagesArea=$('conversation');
const atEnd=()=>messagesArea.scrollHeight-messagesArea.scrollTop-messagesArea.clientHeight<80;
function updateJump(){ $('jump-end').hidden=!messagesArea.clientHeight||atEnd() }
$('jump-end').onclick=()=>{messagesArea.scrollTop=messagesArea.scrollHeight;updateJump()};
messagesArea.addEventListener('scroll',updateJump,{passive:true});
const jumpObserver=new ResizeObserver(updateJump);
jumpObserver.observe(messagesArea);
// The native session publishes a cumulative snapshot. Keep the question
// and answer nodes stable while new chunks arrive, including after resume.
function showProgress(s){
 const active=s.webBusy&&s.kind===kind&&s.state==='running';
 const live=$('live');
 if(!active){
  if(live.hidden)return;
  live.hidden=true;
  $('question').textContent='';
  $('partial').textContent='';
  return;
 }
 const next=s.answer||'',answer=$('partial');
 if(!live.hidden&&$('question').textContent===s.prompt&&answer.textContent===next)return;
 const follow=live.hidden||atEnd();
 $('welcome').hidden=$('starters').hidden=true;
 live.hidden=false;
 if($('question').textContent!==s.prompt)$('question').textContent=s.prompt;
 const node=answer.firstChild;
 if(node&&next.startsWith(node.data))node.appendData(next.slice(node.length));
 else answer.textContent=next;
 if(follow)messagesArea.scrollTop=messagesArea.scrollHeight;
 updateJump();
}
function draw(preserve=false){
 const follow=!preserve||atEnd(),readingY=messagesArea.scrollTop;
 const area=$('conversation'),turns=chats[kind]||[];
 const list=$('turns');
 list.replaceChildren();
 syncPrompt();
 $('welcome').hidden=!!turns.length;
 $('greeting').textContent=ideas[kind][0];
 $('starters').hidden=!!turns.length;
 $('starters').replaceChildren(...ideas[kind].slice(1).map(label=>action(label,()=>edit(label))));
 for(const turn of turns.slice(-40)){
  const q=document.createElement('p');q.className='question';q.textContent=turn.q;
  const a=document.createElement('pre');a.textContent=turn.a;
  const actions=document.createElement('div');actions.className='toolbar';
  actions.append(action('Modifier',()=>edit(turn.q)));
  if(turn.a)actions.append(action('Copier',async e=>{
   const button=e.currentTarget;
   try{await navigator.clipboard.writeText(turn.a);icon(button,'Copié');setTimeout(()=>icon(button,'Copier'),1600)}
   catch{window.getSelection().selectAllChildren(a);$('status').textContent='Réponse sélectionnée. Utilisez Copier.'}
  }));
  if((kind==='Texte'||kind==='Code')&&!turn.q.startsWith('/'))actions.append(action('Régénérer',async()=>{
   if(working||!confirm('Reposer la demande seule dans une nouvelle discussion ? Le brouillon sera remplacé.'))return;
   if(await fresh()){edit(turn.q);$('form').requestSubmit()}
  }));
  list.append(q,a,actions);
 }
 area.scrollTop=follow?area.scrollHeight:readingY;updateJump();
}
let mediaVersion=0;
function clearMedia(){mediaVersion++;if(mediaURL)URL.revokeObjectURL(mediaURL);mediaURL='';$('media').replaceChildren()}
async function showMedia(type){
 clearMedia();
 const version=mediaVersion;
 const res=await fetch('/api/output',{headers:{'X-Claude-Token':token}});if(!res.ok)return;
 const blob=await res.blob();if(version!==mediaVersion)return;
 mediaURL=URL.createObjectURL(blob);
 const element=document.createElement(type==='png'?'img':type==='mp4'?'video':'audio');
 element.src=mediaURL;if(type!=='png')element.controls=true;else element.alt='Création locale';$('media').append(element)
}
let revision=0;
document.addEventListener('visibilitychange',()=>{
 clearTimeout(timer);
 if(!document.hidden&&token&&!submitting)status();
});
let submitting=false;
async function status(){
 const version=++revision;
 try{
  const s=await request('status');if(version!==revision)return;
  const selected=s.workshopModels?.[kind]??s.model;
  const model=selected?'Android · '+selected:'Choisir un modèle dans Claude sur le téléphone';
  const message=s.message||'Prêt';
  if($('model').textContent!==model)$('model').textContent=model;
  if($('status').textContent!==message)$('status').textContent=message;
  const wasLive=!$('live').hidden;
  const finishing=wasLive&&s.state!=='running';
  const follow=finishing&&atEnd();
  const readingY=finishing?messagesArea.scrollTop:0;
  const changed=!connected||working!==s.busy;
  connected=true;working=s.busy;
  if(changed)syncPrompt();
  showProgress(s);
  if(wasLive&&$('live').hidden&&s.state!=='done'){
   if(s.state==='error'&&s.kind===kind&&!$('prompt').value)$('prompt').value=s.prompt;
   draw(true);
   messagesArea.scrollTop=follow?messagesArea.scrollHeight:readingY;
  }
  const setDisabled=(el,disabled)=>{if(el.disabled!==disabled)el.disabled=disabled};
  for(const id of ['max-tokens','fresh'])setDisabled($(id),s.busy);
  setDisabled($('stop'),!s.webBusy);
  document.querySelectorAll('nav button').forEach(b=>setDisabled(b,s.busy));
  if(s.id&&s.state==='done'&&(s.id!==lastId||lastState!=='done')){
   lastId=s.id;lastState=s.state;
   (chats[s.kind]??=[]).push({q:s.prompt,a:s.answer});if(chats[s.kind].length>40)chats[s.kind].shift();if(s.kind===kind){
    draw(true);
    if(wasLive){messagesArea.scrollTop=follow?messagesArea.scrollHeight:readingY;updateJump()}
    if(s.media)await showMedia(s.media);
   }
  }else if(s.id){lastState=s.state;if(s.state!=='done')lastId=s.id}
  if(version===revision&&!document.hidden){clearTimeout(timer);timer=setTimeout(status,s.webBusy?180:s.busy?700:3500)}
 }catch(e){if(version!==revision)return;connected=false;if(!document.hidden)timer=setTimeout(status,10000);$('status').textContent=e.message+' — ouvrez de nouveau WebUI depuis Claude.';$('send').disabled=true;$('stop').disabled=true;$('fresh').disabled=true}
}
document.querySelectorAll('nav button').forEach(b=>b.onclick=()=>{
 if(working||kind===b.dataset.kind)return;
 drafts[kind]=$('prompt').value;
 kind=b.dataset.kind;
 clearTimeout(timer);status();
 $('prompt').placeholder=({Texte:'Pose une question…',Code:'Décris ton projet…',Image:'Décris ton image…',Vidéo:'Décris ta scène…',Musique:'Décris ta musique…'})[kind];
 $('prompt').value=drafts[kind]||'';$('response-limit').hidden=kind!=='Texte'&&kind!=='Code';document.querySelectorAll('nav button').forEach(x=>x.setAttribute('aria-pressed',String(x===b)));clearMedia();draw()
});
$('form').onsubmit=async e=>{
 e.preventDefault();if(working||!connected)return;
 const q=$('prompt').value.trim();if(!q)return;
 working=true;submitting=true;revision++;clearTimeout(timer);$('send').disabled=true;
 try{const payload={kind,prompt:q};if(kind==='Texte'||kind==='Code')payload.max_tokens=Number($('max-tokens').value);const accepted=await request('generate',payload);
  if($('prompt').value.trim()===q)$('prompt').value='';
  syncPrompt();clearMedia();showProgress(accepted);await status()}catch(e){working=false;syncPrompt();$('status').textContent=e.message;timer=setTimeout(status,3500)}finally{submitting=false}
};
$('stop').onclick=async()=>{try{await request('stop',{});await status()}catch(e){$('status').textContent=e.message}};
async function fresh(){
 if(working||!connected)return false;
 working=true;submitting=true;revision++;clearTimeout(timer);
 try{
  await request('new',{kind});chats[kind]=[];$('prompt').value='';clearMedia();draw();await status();return !working;
 }catch(e){working=false;$('status').textContent=e.message;timer=setTimeout(status,3500);return false}finally{submitting=false}
}
$('fresh').onclick=fresh;
$('prompt').onkeydown=e=>{
 if(e.key==='Enter'&&!e.isComposing&&!e.repeat&&!e.shiftKey&&(e.ctrlKey||e.metaKey||(kind==='Texte'&&matchMedia('(pointer:fine)').matches))){
  e.preventDefault();if(!$('send').disabled)$('form').requestSubmit();
 }
};
draw();
if(token)status();else{$('status').textContent='Ouvrez le lien sécurisé dans les paramètres WebUI de Claude.';$('send').disabled=true;$('fresh').disabled=true}
