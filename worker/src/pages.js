/** The two pages: where the app is downloaded, and the admin's dashboard. In the app's own colours. */
const COLOURS = ':root{--ink:#13141c;--blue:#2433e0;--cream:#fff4dc;--dusk:#3a1030;--sky:#9ccbff;--grey:#5b5e6e;--red:#c42d18;--green:#0f7547;--line:#d9cba8}';
const BASE = `${COLOURS}*{box-sizing:border-box}body{margin:0;background:var(--cream);color:var(--ink);font:17px/1.5 "Anek Latin",system-ui,sans-serif}
h1,h2{line-height:1.15;margin:0;font-stretch:125%;text-wrap:balance}a{color:var(--blue)}
button,.button{font:inherit;font-weight:650;border:0;border-radius:99px;padding:12px 22px;min-height:48px;background:var(--blue);color:#fff;cursor:pointer;text-decoration:none;display:inline-flex;align-items:center;justify-content:center}
button.plain{background:#fff;color:var(--blue)}button.red{background:#fff;color:var(--red)}button:disabled{opacity:.55;cursor:default}
:focus-visible{outline:3px solid var(--ink);outline-offset:2px}`;
const escape = (t) => String(t).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
function page(title, css, body, script = '') {
  const nonce = crypto.randomUUID();
  return new Response(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">
<title>${title}</title><style nonce="${nonce}">${BASE}${css}</style></head><body>${body}${script && `<script nonce="${nonce}">${script}</script>`}</body></html>`, {
    headers: {
      'content-type': 'text/html; charset=utf-8', 'x-frame-options': 'DENY',
      'content-security-policy': `default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}'; connect-src 'self'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'`,
    },
  });
}

export const download = (app) => page('Get Maya', `
header{background:var(--sky);color:var(--dusk);padding:72px 24px 56px}main,header>div{max-width:620px;margin:0 auto}main{padding:36px 24px 64px}
h1{font-size:clamp(40px,9vw,64px)}header p{font-size:20px;margin:14px 0 26px;max-width:32ch}h2{font-size:24px;margin:0 0 12px}ol{padding-left:22px;margin:0 0 32px}li{margin:8px 0}.small{color:var(--grey);font-size:15px}.sum{word-break:break-all}`,
`<header><div><h1>Maya</h1><p>She keeps the talk going on your calls, in your own voice.</p>
${app ? '<a class="button" href="/maya.apk">Download for Android</a>' : '<p>The app isn’t here yet.</p>'}</div></header>
<main><h2>Set it up</h2><ol>
<li>Open this page on your Android phone (Android 12 or newer) and download the app.</li>
<li>Open the file. If Android asks, allow your browser to install apps.</li>
<li>Sign in with the Google account the admin added for you.</li>
<li>Make Maya your phone app when she asks, and turn call waiting on.</li></ol>
<p class="small">${app ? `Version ${escape(app.name)}, ${(app.size / 1e6).toFixed(1)} MB. ` : ''}Only people the admin has allowed can use Maya.</p>
${app ? `<p class="small sum">SHA-256: ${escape(app.sha256)}</p>` : ''}</main>`);

export const dashboard = (inside) => (inside ? page('Maya admin', LIST_CSS, LIST, LIST_JS) : page('Maya admin', LOGIN_CSS, LOGIN, LOGIN_JS));

const FIELD = 'label{display:block;font-weight:600;font-size:15px}input{font:inherit;width:100%;margin-top:4px;padding:11px 14px;min-height:48px;border:1.5px solid #858899;border-radius:12px;background:#fff;color:var(--ink)}[role=alert]{color:var(--red);font-weight:600;min-height:26px;margin:10px 0}';
const SEND = `const send=async(method,path,data)=>{const r=await fetch('/admin'+path,{method,headers:data?{'content-type':'application/json'}:{},body:data&&JSON.stringify(data)});const b=await r.json().catch(()=>({}));if(!r.ok){const e=new Error(b.detail||'Something went wrong. Try again.');e.status=r.status;throw e}return b};`;

const LOGIN_CSS = `${FIELD}body{display:grid;place-items:center;min-height:100vh;padding:24px}form{width:100%;max-width:360px}h1{font-size:40px;margin-bottom:24px}label{margin-bottom:16px}button{width:100%}`;
const LOGIN = '<form><h1>Maya admin</h1><label>Username<input name="username" autocomplete="username" autocapitalize="none" required autofocus></label><label>Password<input name="password" type="password" autocomplete="current-password" required></label><p role="alert"></p><button>Sign in</button></form>';
const LOGIN_JS = `${SEND}document.querySelector('form').onsubmit=async(e)=>{e.preventDefault();const f=e.target,b=f.querySelector('button'),a=f.querySelector('[role=alert]');b.disabled=true;a.textContent='';
try{await send('POST','/login',{username:f.username.value,password:f.password.value});location.reload()}catch(x){a.textContent=x.message;b.disabled=false;f.password.select()}};`;

const LIST_CSS = `${FIELD}header{background:var(--sky);color:var(--dusk)}header>div,main{max-width:900px;margin:0 auto;padding:28px 24px}header>div{display:flex;justify-content:space-between;align-items:center;gap:16px;flex-wrap:wrap}
h1{font-size:34px}h2{font-size:24px;margin:0 0 14px}section{margin-bottom:44px}#line{margin:4px 0 0}.add{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:14px;align-items:end}
ul{list-style:none;margin:0;padding:0}li{border-top:1.5px solid var(--line);padding:18px 0;display:grid;grid-template-columns:1fr auto;gap:6px 18px;align-items:center}
.name{font-weight:700;font-size:19px;overflow-wrap:anywhere}.about{color:var(--grey);font-size:15px;overflow-wrap:anywhere}.warn{color:var(--red);font-weight:600}.good{color:var(--green);font-weight:600}
.acts{display:flex;gap:8px;flex-wrap:wrap;justify-content:flex-end}.acts button{padding:8px 16px;min-height:44px;font-size:15px}
dialog{border:0;border-radius:22px;padding:28px;width:min(440px,calc(100vw - 32px));background:var(--cream);color:var(--ink)}dialog::backdrop{background:#13141c99}dialog label{margin:14px 0}dialog .acts{margin-top:18px}.code{font-size:44px;font-weight:700;letter-spacing:.12em;margin:10px 0}
@media(max-width:640px){li{grid-template-columns:1fr}.acts{justify-content:flex-start}}`;
const LIST = `<header><div><div><h1>Who can use Maya</h1><p id="line"></p></div><button class="plain" id="out">Sign out</button></div></header>
<main><section><h2>Add someone</h2><form class="add"><label>Google email<input name="email" type="email" required></label><label>Name<input name="name" maxlength="60"></label><label>Their phone number<input name="phone" type="tel" placeholder="+91"></label><button>Allow</button></form><p role="alert" id="added"></p></section>
<section id="asked" hidden><h2>Asked to join</h2><ul></ul></section><section><h2>People</h2><ul id="people"></ul><p id="none" class="about">Loading…</p></section></main><dialog></dialog>`;
const LIST_JS = `${SEND}
const $=(s,r=document)=>r.querySelector(s),dialog=$('dialog');
const el=(tag,text,cls)=>{const e=document.createElement(tag);if(text!=null)e.textContent=text;if(cls)e.className=cls;return e};
const when=(t)=>t?new Date(t).toLocaleDateString('en-GB',{day:'numeric',month:'short'}):'never';
const act=(text,cls,run)=>{const b=el('button',text,cls);b.type='button';b.onclick=async()=>{b.disabled=true;try{await run()}catch(x){fail(x)}b.disabled=false};return b};
const fail=(x)=>{if(x.status===401)return location.reload();open('That didn’t work',[el('p',x.message)],[close('OK')])};
const close=(t)=>act(t,'plain',()=>dialog.close());
function open(title,body,acts){const a=el('div',null,'acts');a.append(...acts);dialog.replaceChildren(el('h2',title),...body,a);if(!dialog.open)dialog.showModal()}
const input=(text,value,type)=>{const l=el('label',text),i=el('input');i.value=value;i.type=type||'text';l.append(i);return[l,i]};
function edit(u){const[a,name]=input('Name',u.name),[b,phone]=input('Phone number Maya rings',u.phone,'tel'),note=el('p');note.setAttribute('role','alert');
open(u.email,[a,b,note],[close('Cancel'),act('Save','',async()=>{try{await send('PATCH','/api/users/'+u.id,{name:name.value,phone:phone.value});dialog.close();await load()}catch(x){note.textContent=x.message}})])}
function remove(u){const[a,mail]=input('Type '+u.email+' to delete them','');const note=el('p');note.setAttribute('role','alert');
open('Delete '+(u.name||u.email)+'?',[el('p','Their voice, people, notes and recordings are deleted for good. To only stop them using Maya, block them instead.'),a,note],[close('Cancel'),act('Delete for good','red',async()=>{try{await send('DELETE','/api/users/'+u.id,{email:mail.value});dialog.close();await load()}catch(x){note.textContent=x.message}})])}
async function verify(u){const{code}=await send('POST','/api/users/'+u.id+'/verify',{});open('Twilio is calling them',[el('p','Their phone rings in a few seconds, from Twilio. They pick up and type this code on the keypad:'),el('p',code,'code')],[act('Done','',async()=>{dialog.close();await load()})])}
const set=(u,status)=>async()=>{await send('PATCH','/api/users/'+u.id,{status});await load()};
function row(u){const li=el('li'),d=el('div'),a=el('div',null,'acts');d.append(el('div',u.name||u.email,'name'));
if(u.name)d.append(el('div',u.email,'about'));
if(u.status==='asked'){a.append(act('Allow','',set(u,'allowed')),act('Block','red',set(u,'blocked')));li.append(d,a);return li}
if(u.status==='blocked')d.append(el('div','Blocked','warn'));
else d.append(!u.phone?el('div','No phone number, so Maya can’t join their calls','warn'):u.rings===false?el('div',u.phone+' · not verified, so Maya can’t ring it','warn'):u.rings?el('div',u.phone+' · ready','good'):el('div',u.phone,'about'));
d.append(el('div',u.calls+(u.calls===1?' call, ':' calls, ')+Math.round(u.seconds/60)+' min · '+(u.phones?'signed in, ':'')+'last seen '+when(u.seen),'about'));
if(u.status==='allowed'&&u.phone&&u.rings===false)a.append(act('Verify phone','',()=>verify(u)));
a.append(act('Edit','plain',()=>edit(u)),u.status==='blocked'?act('Allow','',set(u,'allowed')):act('Block','red',set(u,'blocked')),act('Delete','red',()=>remove(u)));li.append(d,a);return li}
async function load(){const{users,line}=await send('GET','/api/users'),asked=users.filter(u=>u.status==='asked'),rest=users.filter(u=>u.status!=='asked');
$('#line').textContent=line?'Phone line: '+line.balance.toFixed(2)+' '+line.currency+' left'+(line.trial?', trial account, so each phone must be verified once':''):'The phone line’s balance can’t be read right now';
$('#asked').hidden=!asked.length;$('#asked ul').replaceChildren(...asked.map(row));$('#people').replaceChildren(...rest.map(row));$('#none').textContent=rest.length?'':'Nobody yet.'}
$('form.add').onsubmit=async(e)=>{e.preventDefault();const f=e.target,b=$('button',f),a=$('#added');b.disabled=true;a.textContent='';try{await send('POST','/api/users',{email:f.email.value,name:f.name.value,phone:f.phone.value});f.reset();await load()}catch(x){a.textContent=x.message}b.disabled=false};
$('#out').onclick=async()=>{await send('POST','/logout',{}).catch(()=>{});location.reload()};load().catch(fail);`;
