const el=id=>document.getElementById(id);
let csrf, selected, deadOnly=false, loading=false;
async function request(path,body){
  const r=await fetch('/api/'+path,body?{method:'POST',headers:{
    'Content-Type':'application/json','X-CSRF-TOKEN':csrf},body:JSON.stringify(body)}:{});
  if(r.redirected){location.assign('/login');throw Error('Session expired');}
  if(!r.ok)throw Error('Request failed ('+r.status+'). Refresh and check delivery state.');
  const text=await r.text();
  return text?JSON.parse(text):null;
}
function error(e){el('notice').textContent=e.message;}
async function detail(job){
  selected=job;
  const history=await request('deliveries/'+job.id);
  if(selected?.id!==job.id)return;
  el('selected').textContent=job.subscriber+' / '+job.id.slice(0,8);
  el('route').textContent='Event '+job.event_id;
  el('replay').hidden=job.state!=='DEAD';
  const list=el('history');
  list.replaceChildren();
  for(const h of history){
    const li=document.createElement('li'),meta=document.createElement('small');
    li.textContent=h.outcome.replace('_',' ')+' · '+h.elapsed_ms+' ms';
    meta.textContent=new Date(h.recorded).toLocaleTimeString()+' · '+h.worker;
    li.append(meta);
    list.append(li);
  }
}
async function refresh(){
  if(loading)return;
  loading=true;
  try{
    const data=await request('overview');
    csrf=data.token;
    el('send').disabled=false;
    const counts=Object.fromEntries(data.counts.map(x=>[x.state,x.total]));
    const stats={events:data.events,sent:counts.SENT||0,dead:counts.DEAD||0,
      active:(counts.READY||0)+(counts.SENDING||0)+(counts.RETRY||0)};
    for(const [key,value] of Object.entries(stats))el(key).textContent=value.toLocaleString();
    el('status').textContent='● Connected';
    const rows=deadOnly?await request('dead'):data.recent;
    const list=el('list');
    list.replaceChildren();
    if(!selected&&rows.length)selected=rows[0];
    const current=rows.find(r=>r.id===selected?.id);
    if(current)await detail(current);
    for(const row of rows){
      const tr=list.insertRow();
      const button=document.createElement('button');
      button.textContent=row.id.slice(0,8);
      button.title=row.id;
      if(row.id===selected?.id)tr.className='selected';
      button.onclick=()=>{detail(row).catch(error);list.querySelector('.selected')?.classList.remove('selected');tr.className='selected';};
      tr.insertCell().append(button);
      tr.insertCell().textContent=row.subscriber;
      tr.insertCell().textContent=row.attempts;
      const state=document.createElement('span');
      state.className='state '+row.state;
      state.textContent=row.state;
      tr.insertCell().append(state);
    }
    el('limit').textContent=(deadOnly?'Oldest 100 dead letters':'Latest 40 deliveries')+' · '+data.pending+' events awaiting routing';
  }catch(e){el('status').textContent='Disconnected';error(e);}
  finally{loading=false;}
}
document.querySelector('form').onsubmit=async e=>{
  e.preventDefault();
  try{
    const id=crypto.randomUUID();
    await request('events',{id,topic:el('topic').value,payload:{simulation:el('mode').value}});
    el('notice').textContent='Accepted event '+id;
    selected=null;
    setTimeout(refresh,500);
  }catch(e){error(e);}
};
el('filter').onclick=()=>{
  deadOnly=!deadOnly;selected=null;
  el('filter').textContent=deadOnly?'Show recent':'Show dead letters';
  refresh();
};
el('replay').onclick=async()=>{
  try{
    await request('deliveries/'+selected.id+'/replay',{});
    el('notice').textContent='Queued replay for '+selected.id;
    el('replay').hidden=true;
    await refresh();
  }catch(e){error(e);}
};
refresh();
setInterval(refresh,2500);
