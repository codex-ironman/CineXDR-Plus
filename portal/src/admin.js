export const ADMIN_HTML = `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>CineXDR+ Portal</title>
<style>
:root{--bg:#0d0f14;--card:#161a22;--line:#252b36;--text:#eef1f6;--mute:#8b94a5;--acc:#e5484d;--ok:#2fbf71;--warn:#e9a93a}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.45 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
header{display:flex;align-items:center;gap:12px;padding:14px 18px;border-bottom:1px solid var(--line);position:sticky;top:0;background:var(--bg);z-index:2}
.logo{font-weight:800;font-size:20px;letter-spacing:-.3px}.logo b{color:var(--acc)}
nav{display:flex;gap:6px;overflow:auto;padding:10px 18px;border-bottom:1px solid var(--line)}
nav button{white-space:nowrap}
main{max-width:980px;margin:0 auto;padding:18px}
button,.btn{background:var(--card);color:var(--text);border:1px solid var(--line);border-radius:9px;padding:8px 13px;font:inherit;cursor:pointer}
button.pri{background:var(--acc);border-color:var(--acc);color:#fff;font-weight:600}button.on{background:#fff;color:#000}
button.small{padding:4px 9px;font-size:13px}button.danger{color:#ff8a8a}
input,select,textarea{background:#0f1218;color:var(--text);border:1px solid var(--line);border-radius:9px;padding:9px 11px;font:inherit;width:100%}
label{display:block;font-size:13px;color:var(--mute);margin:10px 0 4px}
.card{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:16px;margin-bottom:14px}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(170px,1fr));gap:10px}
.row{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.item{border-top:1px solid var(--line);padding:12px 0}.item:first-child{border-top:0}
.tag{display:inline-block;font-size:12px;padding:2px 8px;border-radius:99px;background:#232836;color:var(--mute)}
.tag.ok{background:#173a28;color:#7be3a7}.tag.bad{background:#3d1a1c;color:#ff9a9a}.tag.warn{background:#3b2f15;color:#f3c66b}
.mute{color:var(--mute);font-size:13px}.url{word-break:break-all;font-size:13px;color:var(--mute)}
h2{margin:0 0 12px;font-size:18px}.stats{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;margin-bottom:14px}
.stat{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:12px}.stat b{display:block;font-size:24px}
#toast{position:fixed;bottom:18px;left:50%;transform:translateX(-50%);background:#fff;color:#000;padding:10px 16px;border-radius:10px;display:none;z-index:9}
#login{max-width:360px;margin:12vh auto;padding:0 18px}
@media(max-width:600px){.stats{grid-template-columns:repeat(2,1fr)}}
</style></head><body>
<div id="login"><div class="logo" style="font-size:30px;margin-bottom:6px">CineXDR<b>+</b></div><div class="mute">Admin portal</div>
<div class="card" style="margin-top:18px"><label>Admin ID</label><input id="aid" autocomplete="username"><label>Password</label><input id="apw" type="password" autocomplete="current-password">
<div style="margin-top:14px"><button class="pri" onclick="login()">Sign in</button></div><div id="lerr" class="mute" style="color:#ff8a8a;margin-top:10px"></div></div></div>
<div id="app" style="display:none">
<header><div class="logo">CineXDR<b>+</b> <span class="mute" style="font-weight:400">Portal</span></div><div style="flex:1"></div><button class="small" onclick="logout()">Sign out</button></header>
<nav id="tabs"></nav><main id="view"></main></div>
<div id="toast"></div>
<script>
let S=null,tab="users",q="";
const $=s=>document.querySelector(s),esc=s=>String(s??"").replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const toast=t=>{const e=$("#toast");e.textContent=t;e.style.display="block";clearTimeout(e._t);e._t=setTimeout(()=>e.style.display="none",2600)};
const fmt=ms=>ms?new Date(ms).toLocaleDateString("en-IN",{day:"numeric",month:"short",year:"numeric"}):"Never";
const ago=ms=>{if(!ms)return"never";const m=Math.round((Date.now()-ms)/60000);return m<1?"just now":m<60?m+" min ago":m<1440?Math.round(m/60)+" h ago":Math.round(m/1440)+" d ago"};
async function api(path,method="GET",body){const r=await fetch(path,{method,headers:body?{"content-type":"application/json"}:{},body:body?JSON.stringify(body):undefined});const j=await r.json().catch(()=>({ok:false,error:"Bad answer"}));if(r.status===401&&path.startsWith("/admin/api")){show(false);throw new Error(j.error)}if(!j.ok){toast(j.error||"Failed");throw new Error(j.error)}return j}
async function login(){try{await api("/admin/login","POST",{id:$("#aid").value,password:$("#apw").value});show(true)}catch(e){$("#lerr").textContent=e.message}}
async function logout(){await api("/admin/logout","POST");show(false)}
function show(on){$("#login").style.display=on?"none":"block";$("#app").style.display=on?"block":"none";if(on)load()}
async function load(){S=await api("/admin/api/state");render()}
async function act(path,method,body,msg){await api("/admin/api"+path,method,body);if(msg)toast(msg);await load()}
function tabs(){const t=[["users","Users"],["repos","CloudStream repos"],["addons","Stremio add-ons"],["settings","Settings"]];$("#tabs").innerHTML=t.map(([k,n])=>'<button class="'+(tab===k?"on":"")+'" onclick="tab=\\''+k+'\\';render()">'+n+'</button>').join("")}
function status(u){const now=S.now;if(u.blocked)return'<span class="tag bad">Blocked</span>';if(u.expires_at&&u.expires_at<now)return'<span class="tag bad">Expired</span>';if(u.expires_at&&u.expires_at-now<3*864e5)return'<span class="tag warn">Expiring</span>';return'<span class="tag ok">Active</span>'}
function render(){tabs();const v=$("#view");
if(tab==="users"){const now=S.now,act_=S.users.filter(u=>!u.blocked&&(!u.expires_at||u.expires_at>now)).length;
const list=S.users.filter(u=>!q||(u.id+" "+u.name+" "+u.note).toLowerCase().includes(q.toLowerCase()));
v.innerHTML='<div class="stats"><div class="stat"><span class="mute">Users</span><b>'+S.users.length+'</b></div><div class="stat"><span class="mute">Active</span><b>'+act_+'</b></div><div class="stat"><span class="mute">Repos</span><b>'+S.repos.length+'</b></div><div class="stat"><span class="mute">Add-ons</span><b>'+S.addons.length+'</b></div></div>'+
'<div class="card"><h2>Create new user</h2><div class="grid"><div><label>User ID</label><input id="nid" placeholder="e.g. rahul01"></div><div><label>Password</label><input id="npw"></div><div><label>Name</label><input id="nname"></div><div><label>Validity (days, 0 = never ends)</label><input id="ndays" type="number" value="30"></div><div><label>Devices allowed (0 = any)</label><input id="ndev" type="number" value="1"></div><div><label>Note</label><input id="nnote" placeholder="phone, payment…"></div></div><div style="margin-top:12px" class="row"><button class="pri" onclick="createUser()">Create user</button><button onclick="$(\\'#npw\\').value=Math.random().toString(36).slice(2,8)">Random password</button></div></div>'+
'<div class="card"><div class="row" style="margin-bottom:6px"><h2 style="margin:0;flex:1">All users</h2><input style="max-width:220px" placeholder="Search" value="'+esc(q)+'" oninput="q=this.value;render();this.focus();this.setSelectionRange(99,99)"></div>'+
(list.length?list.map(u=>'<div class="item"><div class="row"><b>'+esc(u.id)+'</b>'+status(u)+'<span class="mute">'+esc(u.name)+'</span></div><div class="mute">Valid till: <b style="color:var(--text)">'+fmt(u.expires_at)+'</b> · Devices: '+u.devices.length+'/'+(u.max_devices||"∞")+' · Last seen '+ago(u.last_seen)+(u.note?' · '+esc(u.note):'')+'</div>'+
(u.devices.length?'<div class="mute">'+u.devices.map(d=>esc(d.name||d.device)+' ('+ago(d.last_seen)+')').join(", ")+'</div>':'')+
'<div class="row" style="margin-top:8px"><button class="small" onclick="extend(\\''+u.id+'\\',30)">+30 days</button><button class="small" onclick="extend(\\''+u.id+'\\',90)">+90</button><button class="small" onclick="extend(\\''+u.id+'\\',365)">+1 year</button><button class="small" onclick="extendAsk(\\''+u.id+'\\')">Set…</button>'+
'<button class="small '+(u.blocked?'':'danger')+'" onclick="act(\\'/users/'+encodeURIComponent(u.id)+'/block\\',\\'POST\\',{blocked:'+(!u.blocked)+'},\\''+(u.blocked?'Unblocked':'Blocked')+'\\')">'+(u.blocked?'Unblock':'Block')+'</button>'+
'<button class="small" onclick="pw(\\''+u.id+'\\')">Password</button><button class="small" onclick="act(\\'/users/'+encodeURIComponent(u.id)+'/reset-devices\\',\\'POST\\',{},\\'Devices reset\\')">Reset devices</button><button class="small" onclick="edit(\\''+u.id+'\\')">Edit</button><button class="small danger" onclick="del(\\''+u.id+'\\')">Delete</button></div></div>').join(""):'<div class="mute">No users yet.</div>')+'</div>'}
if(tab==="repos"){v.innerHTML='<div class="card"><h2>Add CloudStream repo</h2><label>Repo address (repo.json)</label><input id="rurl" placeholder="https://raw.githubusercontent.com/…/repo.json"><div class="grid"><div><label>Name (optional)</label><input id="rname"></div><div><label>Install extensions</label><select id="rmode"><option value="all">All extensions</option><option value="some">Only these…</option><option value="none">None (user picks)</option></select></div><div><label>Extension names (comma)</label><input id="rplug" placeholder="only for “Only these”"></div></div><label class="row" style="color:var(--text)"><input type="checkbox" id="rforce" style="width:auto"> Add anyway if it can’t be read now</label><div style="margin-top:10px"><button class="pri" onclick="addRepo()">Add repo</button></div></div><div class="card"><h2>Repos in the app</h2>'+
(S.repos.length?S.repos.map((r,i)=>'<div class="item"><div class="row"><b>'+esc(r.name||"Repo")+'</b>'+(r.enabled?'<span class="tag ok">On</span>':'<span class="tag">Off</span>')+'<span class="tag">'+(r.install_all?'All extensions':r.plugins?'Some: '+esc(r.plugins):'User picks')+'</span></div><div class="url">'+esc(r.url)+'</div><div class="row" style="margin-top:8px"><button class="small" onclick="act(\\'/repos/'+r.id+'/move\\',\\'POST\\',{up:true})" '+(i?'':'disabled')+'>↑</button><button class="small" onclick="act(\\'/repos/'+r.id+'/move\\',\\'POST\\',{up:false})">↓</button><button class="small" onclick="act(\\'/repos/'+r.id+'\\',\\'POST\\',{enabled:'+(!r.enabled)+'})">'+(r.enabled?'Turn off':'Turn on')+'</button><button class="small" onclick="act(\\'/repos/'+r.id+'\\',\\'POST\\',{install_all:'+(!r.install_all)+'})">'+(r.install_all?'User picks':'Install all')+'</button><button class="small" onclick="plugs('+r.id+')">Extensions…</button><button class="small danger" onclick="if(confirm(\\'Remove this repo from every app?\\'))act(\\'/repos/'+r.id+'\\',\\'DELETE\\',null,\\'Removed\\')">Remove</button></div></div>').join(""):'<div class="mute">No repos yet.</div>')+'</div>'}
if(tab==="addons"){v.innerHTML='<div class="card"><h2>Add Stremio add-on</h2><label>Add-on address (manifest.json or stremio://)</label><input id="aurl" placeholder="https://…/manifest.json"><div class="grid"><div><label>Name (optional)</label><input id="aname"></div></div><label class="row" style="color:var(--text)"><input type="checkbox" id="aforce" style="width:auto"> Add anyway if it can’t be read now</label><div style="margin-top:10px"><button class="pri" onclick="addAddon()">Add add-on</button></div></div><div class="card"><h2>Add-ons in the app</h2><div class="mute" style="margin-bottom:8px">Order here = order in the app. “Off” keeps it installed but turned off.</div>'+
(S.addons.length?S.addons.map((a,i)=>'<div class="item"><div class="row">'+(a.logo?'<img src="'+esc(a.logo)+'" style="width:28px;height:28px;border-radius:6px;object-fit:cover">':'')+'<b>'+esc(a.name||"Add-on")+'</b>'+(a.enabled?'<span class="tag ok">On</span>':'<span class="tag">Off</span>')+'</div><div class="url">'+esc(a.url)+'</div><div class="row" style="margin-top:8px"><button class="small" onclick="act(\\'/addons/'+a.id+'/move\\',\\'POST\\',{up:true})" '+(i?'':'disabled')+'>↑</button><button class="small" onclick="act(\\'/addons/'+a.id+'/move\\',\\'POST\\',{up:false})">↓</button><button class="small" onclick="act(\\'/addons/'+a.id+'\\',\\'POST\\',{enabled:'+(!a.enabled)+'})">'+(a.enabled?'Turn off':'Turn on')+'</button><button class="small danger" onclick="if(confirm(\\'Remove this add-on from every app?\\'))act(\\'/addons/'+a.id+'\\',\\'DELETE\\',null,\\'Removed\\')">Remove</button></div></div>').join(""):'<div class="mute">No add-ons yet.</div>')+'</div>'}
if(tab==="settings"){const s=S.settings,k=s.keys||{};const f=(id,n,p)=>'<div><label>'+n+'</label><input id="k_'+id+'" value="'+esc(k[id]||"")+'" placeholder="'+(p||"leave empty to not set")+'"></div>';
v.innerHTML='<div class="card"><h2>App control</h2><label class="row" style="color:var(--text)"><input type="checkbox" id="slock" style="width:auto" '+(s.locked?"checked":"")+'> Lock sources: remove repos and add-ons that users add themselves</label><label>Message shown in the app (once per check)</label><input id="snotice" value="'+esc(s.notice)+'" placeholder="e.g. New movies added!"></div>'+
'<div class="card"><h2>Stremio &amp; streaming keys (given to every app)</h2><div class="grid">'+f("realDebrid","Real-Debrid API key")+f("allDebrid","AllDebrid key")+f("torbox","TorBox key")+f("tmdb","TMDB API key")+f("openSubtitles","OpenSubtitles key")+f("subdl","SubDL key")+'</div></div><button class="pri" onclick="saveSettings()">Save settings</button><p class="mute">Apps check the portal when they open and every 15 minutes.</p>'}}
async function createUser(){await act("/users","POST",{id:$("#nid").value,password:$("#npw").value,name:$("#nname").value,days:+$("#ndays").value,max_devices:+$("#ndev").value,note:$("#nnote").value},"User created")}
const enc_=id=>encodeURIComponent(id);
function extend(id,days){act("/users/"+enc_(id)+"/extend","POST",{days},"Extended by "+days+" days")}
function extendAsk(id){const d=prompt("Valid till which date? (YYYY-MM-DD), or 'never'");if(!d)return;act("/users/"+enc_(id)+"/extend","POST",d.trim().toLowerCase()==="never"?{never:true}:{date:d.trim()},"Validity set")}
function pw(id){const p=prompt("New password for "+id+" (signs out its devices)");if(p)act("/users/"+enc_(id)+"/password","POST",{password:p},"Password changed")}
function edit(id){const u=S.users.find(x=>x.id===id);const name=prompt("Name",u.name);if(name===null)return;const note=prompt("Note",u.note);if(note===null)return;const dev=prompt("Devices allowed (0 = any)",u.max_devices);if(dev===null)return;act("/users/"+enc_(id)+"/edit","POST",{name,note,max_devices:+dev},"Saved")}
function del(id){if(confirm("Delete user "+id+"?"))act("/users/"+enc_(id),"DELETE",null,"Deleted")}
function plugs(rid){const r=S.repos.find(x=>x.id===rid);const p=prompt("Extensions to install (names, comma separated). Empty = user picks.",r.plugins||"");if(p!==null)act("/repos/"+rid,"POST",{plugins:p,install_all:false},"Saved")}
async function addRepo(){const mode=$("#rmode").value;await act("/repos","POST",{url:$("#rurl").value,name:$("#rname").value,install_all:mode==="all",plugins:mode==="some"?$("#rplug").value:"",force:$("#rforce").checked},"Repo added")}
async function addAddon(){await act("/addons","POST",{url:$("#aurl").value,name:$("#aname").value,force:$("#aforce").checked},"Add-on added")}
async function saveSettings(){const keys={};for(const k of["realDebrid","allDebrid","torbox","tmdb","openSubtitles","subdl"])keys[k]=$("#k_"+k).value;await act("/settings","POST",{locked:$("#slock").checked,notice:$("#snotice").value,keys},"Settings saved")}
document.addEventListener("keydown",e=>{if(e.key==="Enter"&&$("#login").style.display!=="none")login()});
fetch("/admin/api/state").then(r=>r.ok?show(true):show(false)).catch(()=>show(false));
</script></body></html>`;
