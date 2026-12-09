'use strict';
const $=id=>document.getElementById(id),G=GuideModel;
let channels=[],visible=[],base='',selected=-1,filter='',digits='',digitTimer,start=G.floor(Date.now()),cursor=Date.now(),rows=[];
let classicChannelFilter=null,latestGuideEnd=0;
let earliestGuideStart=Infinity,programmePress=null,miniPlayer=false;
let rememberedStream='';
const guideSpan=()=>window.classicShell?G.slot*3:G.span;
let observer=null,scrollFrame=0,scrollTarget=0,detailsPending=null,detailsQueued=false;
let guideDirty=true,timelineQueued=false;
const mountedRows=new Set();
const timeFormat=new Intl.DateTimeFormat(undefined,{hour:'numeric',minute:'2-digit'});
const dateFormat=new Intl.DateTimeFormat(undefined,{weekday:'short',month:'short',day:'numeric'});
const surfaceAnimations=new WeakMap();
let reduceMotion=typeof matchMedia==='function'?matchMedia('(prefers-reduced-motion: reduce)'):null;
function animateSurface(element){
  if(reduceMotion?.matches||typeof element.animate!=='function')return;
  surfaceAnimations.get(element)?.cancel();
  surfaceAnimations.set(element,element.animate([{opacity:.86},{opacity:1}],{duration:115,easing:'ease-out'}));
}
window.message=text=>{$('message').textContent=text;};
const time=value=>Number.isFinite(value)?timeFormat.format(value):'';
const live=c=>G.at(c,Date.now());
const artwork=new Map();
function decodedImage(url){
  if(artwork.has(url))return artwork.get(url);
  const promise=new Promise(resolve=>{const probe=new Image();probe.onload=()=>resolve(url);probe.onerror=()=>resolve(null);probe.src=url;});artwork.set(url,promise);return promise;
}
function logo(img,c){
  const abc=c.name.toLowerCase()==='abc kids/family';
  const local='/logos/'+(abc?G.abcSlug():G.slug(c.name))+'.png';let primary=local;
  try{if(c.app_logo&&!abc&&/^\/logos\/[a-z0-9_]+\.png$/.test(c.app_logo))primary=c.app_logo;else if(c.logo&&!abc){const url=new URL(c.logo,base+'/');if(['http:','https:'].includes(url.protocol))primary=url.href;}}catch(_){}
  if(img.dataset.source===primary)return;img.dataset.source=primary;
  // Never assign a failing/pending URL to a visible <img>: no broken-image flash.
  img.hidden=false;img.alt='';img.style.visibility='hidden';
  decodedImage(primary).then(url=>url||(primary!==local?decodedImage(local):null)).then(url=>{
    if(img.dataset.source!==primary)return;
    if(url){img.src=url;img.style.visibility='visible';}
  });
}
function details(c,programme){
  const row=programme||live(c);
  $('station-name').textContent=[c.number,c.name].filter(Boolean).join(' · ');$('detail-logo').dataset.channel=channels.indexOf(c);logo($('detail-logo'),c);
  $('title').textContent=row&&!row.gap?row.title:c.name;
  $('programme-time').textContent=row&&!row.gap?`${time(row.a)} – ${time(row.b)} · ${Math.round((row.b-row.a)/60000)} min${G.live(row)?' · ON NOW':''}`:'Live TV';
  $('description').textContent=(row?.description||'No programme description available.').replace(/\s+/g,' ').trim();
  requestAnimationFrame(wrapDescription);
}
function focusCell(r,col){
  if(!rows[r])return;
  mountProgrammes(rows[r]);
  let target=col===-1?rows[r].channel:rows[r].cells.find(b=>Number(b.dataset.a)<=cursor&&Number(b.dataset.b)>cursor)||rows[r].cells[0];
  target.focus({preventScroll:true});
}
function updateTimelineHeader(){
  const ticks=$('times'),count=guideSpan()/G.slot;
  $('date').textContent=dateFormat.format(start);
  if(ticks.children.length!==count){
    ticks.replaceChildren(...Array.from({length:count},()=>document.createElement('time')));
  }
  for(let n=0;n<count;n++)ticks.children[n].textContent=time(start+n*G.slot);
  updateNowMarker();
}
function updateNowMarker(){
  const marker=$('classic-now');
  if(!marker)return;
  const position=(Date.now()-start)/guideSpan();
  marker.hidden=position<0||position>=1;
  if(!marker.hidden)marker.style.left=(233+position*645)+'px';
}
function render(){
  if(observer)observer.disconnect();observer=null;
  if(scrollFrame){cancelAnimationFrame(scrollFrame);scrollFrame=0;}
  guideDirty=false;mountedRows.clear();
  visible=channels.map((c,i)=>({c,i})).filter(({c})=>c.name.toLowerCase().replace(/[^a-z0-9]/g,'')!=='csichannel'&&(!filter||c.provider===filter)&&(!classicChannelFilter||classicChannelFilter(c)));rows=[];
  $('count').textContent=visible.length+' CHANNELS';updateTimelineHeader();
  visible.forEach(({c,i},r)=>{
    const row=document.createElement('div');row.className='guide-row';row.setAttribute('role','row');row.dataset.row=r;
    const button=document.createElement('button');button.className='channel';button.dataset.index=i;button.dataset.r=r;button.dataset.col=-1;button.setAttribute('aria-pressed',String(i===selected));
    const number=document.createElement('span');number.className='number';number.textContent=c.number||'—';
    const img=document.createElement('img');img.dataset.channel=i;const name=document.createElement('span');name.className='name';name.textContent=c.name;button.append(number,img,name);
    button.onfocus=()=>{mountProgrammes(rows[r]);reveal(row);queueDetails(c);};
    button.onclick=()=>watch(i);row.append(button);
    const track=document.createElement('div');track.className='track';
    row.append(track);rows.push({channel:button,cells:[],track,node:row,c,img,index:i,r,windowStart:null});
  });
  $('channels').replaceChildren(...rows.map(entry=>entry.node));
  if(typeof IntersectionObserver!=='undefined'){
    observer=new IntersectionObserver(entries=>{
      for(const item of entries){
        const entry=rows[Number(item.target.dataset.row)];
        if(!entry||entry.node!==item.target)continue;
        if(item.isIntersecting)mountProgrammes(entry);
        else if(!entry.node.contains(document.activeElement)&&mountedRows.delete(entry)){
          entry.track.replaceChildren();entry.cells=[];entry.windowStart=null;
        }
      }
    },{root:$('channels'),rootMargin:'128px 0px'});
    rows.forEach(entry=>observer.observe(entry.node));
  }else rows.forEach(mountProgrammes);
}
function queueDetails(c,p){
  // The classic guide draws details only when the programme info screen opens.
  if(window.classicShell)return;
  detailsPending=[c,p];if(detailsQueued)return;detailsQueued=true;
  requestAnimationFrame(()=>{detailsQueued=false;if(detailsPending)details(...detailsPending);});
}
function mountProgrammes(entry){
  if(!entry||entry.windowStart===start)return;
  entry.windowStart=start;mountedRows.add(entry);
  const {c,r,track,index:i}=entry;logo(entry.img,c);
  entry.cells=[];
  G.rows(c,start,start+guideSpan()).forEach((p,col)=>{
      const cell=document.createElement('button');cell.className='programme'+(p.gap?' gap':'');cell.textContent=p.title;cell.style.left=p.left+'%';cell.style.width=p.width+'%';
      Object.assign(cell.dataset,{index:i,r,col,a:p.clipA,b:p.clipB});cell.setAttribute('aria-label',`${c.name}: ${p.title}, ${time(p.a)}`);
      cell.onfocus=()=>{reveal(entry.node);queueDetails(c,p);};
      if(!p.gap)cell.dataset.programmeStart=p.a;
      cell.onclick=()=>{
        if(!p.gap&&p.b<=Date.now()&&TV.programme)TV.programme(i,p.a);
        else if(window.classicShell||p.gap||G.live(p))watch(i);
        else message('Upcoming programme · Select the channel name to watch live');
      };
      entry.cells.push(cell);
    });
  track.replaceChildren(...entry.cells);
}
function shiftTimeline(nextStart,nextCursor,row){
  start=nextStart;cursor=nextCursor;updateTimelineHeader();
  focusCell(row,0);
  if(timelineQueued)return;
  timelineQueued=true;
  requestAnimationFrame(()=>{
    timelineQueued=false;
    if(!guideDirty)mountedRows.forEach(mountProgrammes);
  });
}
function watch(index){if(selected===index)TV.fullscreen();else{message('Connecting…');TV.play(index);}}
function reveal(row){
  const list=$('channels');
  if(window.classicShell){
    const pageSize=miniPlayer?6:8;
    const top=Math.min(Math.max(0,list.scrollHeight-list.clientHeight),Math.floor(Number(row.dataset.row)/pageSize)*pageSize*32);
    if(!Number.isFinite(top)||Math.abs(top-list.scrollTop)<1)return;
    list.scrollTop=top;animateSurface(list);return;
  }
  if(!Number.isFinite(row.offsetTop)||!Number.isFinite(list.clientHeight))return;
  scrollTarget=Math.min(Math.max(0,list.scrollHeight-list.clientHeight),G.scrollTarget(list.scrollTop,row.offsetTop,row.offsetHeight,list.clientHeight));
  if(reduceMotion?.matches){list.scrollTop=scrollTarget;return;}
  if(scrollFrame)return;
  const tick=()=>{const delta=scrollTarget-list.scrollTop;if(Math.abs(delta)<.8){list.scrollTop=scrollTarget;scrollFrame=0;return;}list.scrollTop+=delta*.5;scrollFrame=requestAnimationFrame(tick);};
  scrollFrame=requestAnimationFrame(tick);
}
window.clearChannels=()=>{selected=-1;channels=[];latestGuideEnd=0;earliestGuideStart=Infinity;render();window.classicShell?.renderMenu();document.body.classList.remove('playing');};
window.rememberChannel=stream=>{rememberedStream=typeof stream==='string'?stream:'';};
function setPlaying(index){
  if(index===selected)return;
  rows.find(row=>row.index===selected)?.channel.setAttribute('aria-pressed','false');
  selected=index;
  rows.find(row=>row.index===selected)?.channel.setAttribute('aria-pressed','true');
}
window.stopped=()=>{setPlaying(-1);document.body.classList.remove('playing');};
window.setChannels=(data,url)=>{
  const old=channels[selected]?.stream,focused=document.activeElement,oldFocus=channels[Number(focused?.dataset?.index)]?.stream;
  const oldColumn=Number(focused?.dataset?.col??-1);
  const oldScroll=$('channels').scrollTop||0,hadChannels=channels.length>0;
  channels=data;base=url;
  latestGuideEnd=0;
  earliestGuideStart=Infinity;
  for(const channel of channels)for(const programme of channel.schedule||[]){
    const end=Date.parse(programme.end);
    if(end>latestGuideEnd)latestGuideEnd=end;
    const begin=Date.parse(programme.start);
    if(begin<earliestGuideStart)earliestGuideStart=begin;
  }
  selected=old?data.findIndex(c=>c.stream===old):-1;
  guideDirty=true;
  if(window.classicShell?.menuVisible){message(data.length?`${data.length} channels · Guide updated`:'No channels loaded. Refresh in System Setup.');window.classicShell.renderMenu();return;}
  if(window.catalogueMode||window.classicShell?.modalVisible)return;
  render();
  message(window.classicShell?`${rows.length} in category`:'Choose a channel · Guide times use this device’s timezone');
  const focusIndex=oldFocus?data.findIndex(c=>c.stream===oldFocus):-1;
  const row=visible.findIndex(({i})=>i===focusIndex);
  if(hadChannels&&row>=0){
    focusCell(row,oldColumn);
    if(!window.classicShell)$('channels').scrollTop=oldScroll;
    layout();
  }else restoreFocus();
};
function preferredGuideRow(){
  const active=rows.findIndex(row=>row.index===selected);
  const remembered=rememberedStream?rows.findIndex(row=>row.c.stream===rememberedStream):-1;
  return active>=0?active:Math.max(0,remembered);
}
window.restoreFocus=(column=-1)=>{
  if(window.classicShell?.menuVisible){window.classicShell.renderMenu(true);return;}
  if(window.catalogueMode){window.restoreVodFocus();return;}
  if(guideDirty)render();
  if(rows.length)focusCell(preferredGuideRow(),column);
  else (window.classicShell?.tabButton()||$('settings')).focus();
  layout();
};
window.backToMenu=()=>{
  if([...document.querySelectorAll('nav button')].includes(document.activeElement))return false;
  $(window.currentTab||'all').focus({preventScroll:true});
  return true;
};
window.playing=index=>{setPlaying(index);document.body.classList.add('playing');if(channels[index])queueDetails(channels[index]);};
window.openPlayingGuide=()=>{
  window.classicShell?.guide();
  classicChannelFilter=null;filter='';start=G.floor(Date.now());cursor=Date.now();
  document.querySelectorAll('nav button').forEach(b=>b.setAttribute('aria-pressed',String(b.id==='all')));
  render();if(rows.length)focusCell(preferredGuideRow(),0);else (window.classicShell?.tabButton()||$('settings')).focus();layout();
};
function group(value,column=-1){filter=value;document.querySelectorAll('nav button').forEach(b=>b.setAttribute('aria-pressed',String(b.id===({'':'all',binge:'entertainment',kayo:'sport',freeview:'freeview'}[value]))));render();restoreFocus(column);}
window.showLiveGuide=(predicate=null)=>{classicChannelFilter=predicate;start=G.floor(Date.now());cursor=Date.now();group('',window.classicShell?0:-1);};
$('all').onclick=()=>window.showLiveGuide();
$('settings').onclick=()=>TV.settings();$('refresh').onclick=()=>TV.refresh();
function cancelChannelDigits(){
  const box=$('digits');
  const visible=Boolean(box.textContent);
  clearTimeout(digitTimer);
  digits='';
  box.textContent='';
  return visible;
}
window.cancelChannelDigits=cancelChannelDigits;
const programmeKey=event=>['Enter','Accept','Select',' '].includes(event.key);
document.addEventListener('keyup',event=>{
  if(!programmePress||!programmeKey(event))return;
  const {cell,pressed}=programmePress;
  programmePress=null;
  event.preventDefault();
  if(cell!==document.activeElement||window.classicShell?.menuVisible||window.catalogueMode)return;
  if(event.timeStamp-pressed>=550)TV.programme(Number(cell.dataset.index),Number(cell.dataset.programmeStart));
  else cell.onclick();
});
document.addEventListener('contextmenu',event=>{
  const cell=event.target?.closest?.('button[data-programme-start]');
  if(!cell||!TV.programme)return;
  event.preventDefault();
  if(!programmePress)TV.programme(Number(cell.dataset.index),Number(cell.dataset.programmeStart));
});
function commitChannelDigits(){
  const number=Number(digits);
  cancelChannelDigits();
  if(window.catalogueMode||window.classicShell?.modalVisible)return;
  const index=channels.findIndex(channel=>channel.number!=null&&Number(channel.number)===number);
  if(index>=0){
    TV.play(index);
    return;
  }
  $('digits').textContent='No channel '+number;
  digitTimer=setTimeout(cancelChannelDigits,1300);
}
document.addEventListener('keydown',event=>{
  if(window.catalogueMode||window.classicShell?.modalVisible||event.target?.matches?.('input, textarea, [contenteditable]'))return;
  const f=document.activeElement,r=Number(f.dataset.r),col=Number(f.dataset.col),inGrid=f.dataset.r!==undefined;
  const nav=[...document.querySelectorAll('nav button')];
  if(/^\d$/.test(event.key)){
    event.preventDefault();
    if(!event.repeat){
      clearTimeout(digitTimer);
      digits=(digits+event.key).slice(-4);
      $('digits').textContent=digits;
      digitTimer=setTimeout(commitChannelDigits,1200);
    }
    return;
  }
  if(digits&&['Enter','Accept','Select'].includes(event.key)){
    event.preventDefault();
    event.stopImmediatePropagation?.();
    if(!event.repeat)commitChannelDigits();
    return;
  }
  if(TV.programme&&f.dataset.programmeStart!==undefined&&programmeKey(event)){
    event.preventDefault();
    if(!event.repeat)programmePress={cell:f,pressed:event.timeStamp};
    return;
  }
  if(!event.key.startsWith('Arrow')||window.classicShell?.menuVisible||window.classicShell?.modalVisible||window.classicShell?.appsVisible)return;event.preventDefault();
  if(!inGrid){const n=nav.indexOf(f);if(event.key==='ArrowDown')restoreFocus();else if(event.key==='ArrowLeft'||event.key==='ArrowRight')nav[Math.max(0,Math.min(nav.length-1,n+(event.key==='ArrowRight'?1:-1)))].focus();return;}
  if(event.key==='ArrowDown'||event.key==='ArrowUp'){
    if(r===0&&event.key==='ArrowUp'){(window.classicShell?.tabButton?.()||$('all')).focus();return;}
    focusCell(Math.max(0,Math.min(rows.length-1,r+(event.key==='ArrowDown'?1:-1))),col);return;
  }
  if(event.key==='ArrowLeft'){
    if(col===-1){(window.classicShell?.tabButton?.()||$('all')).focus();return;}
    if(col===0){
      const now=G.floor(Date.now());
      const limit=TV.programme?Math.min(now,Math.max(now-12*G.slot,G.floor(earliestGuideStart))):now;
      if(start>limit){const earlier=Math.max(limit,start-G.slot);shiftTimeline(earlier,earlier,r);}
      else focusCell(r,-1);
      return;
    }
    const next=rows[r].cells[col-1];cursor=(Number(next.dataset.a)+Number(next.dataset.b))/2;next.focus({preventScroll:true});return;
  }
  if(col===-1){cursor=Math.max(start,Math.min(Date.now(),start+guideSpan()-1));focusCell(r,0);return;}
  if(col<rows[r].cells.length-1){const next=rows[r].cells[col+1];cursor=(Number(next.dataset.a)+Number(next.dataset.b))/2;next.focus({preventScroll:true});return;}
  const edge=start+guideSpan();
  if(edge<latestGuideEnd){
    shiftTimeline(start+G.slot,edge,r);
  }else message('End of available schedule');
});
function wrapDescription(){if(window.classicShell)return;const article=document.querySelector('article'),description=$('description'),available=article.getBoundingClientRect().bottom-description.getBoundingClientRect().top-$('message').getBoundingClientRect().height-22;if(!Number.isFinite(available))return;const height=parseFloat(getComputedStyle(description).lineHeight)||20;description.style.webkitLineClamp=String(Math.max(1,Math.min(6,Math.floor(available/height))));}
function layout(){
  if(miniPlayer){
    const box=$('mini-preview');
    if(box){
      const r=box.getBoundingClientRect();
      TV.rect((r.x+2)/innerWidth,(r.y+2)/innerHeight,(r.width-4)/innerWidth,(r.height-4)/innerHeight);
    }
  }
  wrapDescription();
}
window.setMiniPlayer=enabled=>{
  miniPlayer=enabled;
  document.body.classList[enabled?'add':'remove']('mini-player');
  const box=$('mini-preview');
  if(box)box.hidden=!enabled;
  requestAnimationFrame(()=>{
    const row=rows[Number(document.activeElement?.dataset?.r)];
    if(row)reveal(row.node);
    layout();
  });
};
window.addEventListener('resize',layout);setInterval(()=>{const clock=$('clock');if(!clock.hidden)clock.textContent=time(Date.now());},1000);
setInterval(updateNowMarker,10000);
setInterval(()=>document.querySelectorAll('img[data-channel]').forEach(img=>{const c=channels[Number(img.dataset.channel)];if(c)logo(img,c);}),30000);
requestAnimationFrame(()=>{layout();TV.ready();});
