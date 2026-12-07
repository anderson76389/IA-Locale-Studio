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
function draw(){
 $('conversation').replaceChildren();
 for(const turn of chats[kind]||[]){
  const q=document.createElement('p');q.className='question';q.textContent=turn.q;
  const a=document.createElement('pre');a.textContent=turn.a;
  $('conversation').append(q,a);
 }
}
function clearMedia(){if(mediaURL)URL.revokeObjectURL(mediaURL);mediaURL='';$('media').replaceChildren()}
async function showMedia(type){
 clearMedia();
 const res=await fetch('/api/output',{headers:{'X-Claude-Token':token}});if(!res.ok)return;
 mediaURL=URL.createObjectURL(await res.blob());
 const element=document.createElement(type==='png'?'img':type==='mp4'?'video':'audio');
 element.src=mediaURL;if(type!=='png')element.controls=true;else element.alt='Création locale';$('media').append(element)
}
async function status(){
 try{
  const s=await request('status');
  $('model').textContent=s.model?'Modèle : '+s.model:'Choisir un modèle dans Claude sur le téléphone';
  $('status').textContent=s.message||'Prêt';
  working=s.busy;$('max-tokens').disabled=s.busy;$('send').disabled=s.busy;$('stop').disabled=!s.webBusy;$('fresh').disabled=s.busy;
  document.querySelectorAll('nav button').forEach(b=>b.disabled=s.busy);
  if(s.id&&s.state==='done'&&(s.id!==lastId||lastState!=='done')){
   lastId=s.id;lastState=s.state;
   (chats[s.kind]??=[]).push({q:s.prompt,a:s.answer});if(s.kind===kind){draw();if(s.media)await showMedia(s.media)}
  }else if(s.id){lastState=s.state;if(s.state!=='done')lastId=s.id}
  clearTimeout(timer);timer=setTimeout(status,s.busy?700:2500)
 }catch(e){$('status').textContent=e.message+' — ouvrez de nouveau WebUI depuis Claude.';$('send').disabled=true;$('stop').disabled=true;$('fresh').disabled=true}
}
document.querySelectorAll('nav button').forEach(b=>b.onclick=()=>{
 if(working)return;kind=b.dataset.kind;$('response-limit').hidden=kind!=='Texte'&&kind!=='Code';document.querySelectorAll('nav button').forEach(x=>x.setAttribute('aria-pressed',String(x===b)));clearMedia();draw()
});
$('form').onsubmit=async e=>{
 e.preventDefault();if(working)return;
 const q=$('prompt').value.trim();if(!q)return;
 $('send').disabled=true;
 try{const payload={kind,prompt:q};if(kind==='Texte'||kind==='Code')payload.max_tokens=Number($('max-tokens').value);await request('generate',payload);$('prompt').value='';clearMedia();await status()}catch(e){$('status').textContent=e.message;$('send').disabled=false}
};
$('stop').onclick=async()=>{try{await request('stop',{});await status()}catch(e){$('status').textContent=e.message}};
$('fresh').onclick=async()=>{try{await request('new',{kind});chats[kind]=[];clearMedia();draw();await status()}catch(e){$('status').textContent=e.message}};
if(token)status();else{$('status').textContent='Ouvrez le lien sécurisé dans les paramètres WebUI de Claude.';$('send').disabled=true;$('fresh').disabled=true}
