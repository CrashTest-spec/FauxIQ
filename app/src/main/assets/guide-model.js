'use strict';
const indexedSchedules = new WeakMap();
function scheduleFor(channel) {
  const schedule = channel.schedule;
  if (!Array.isArray(schedule)) return [];
  const cached = indexedSchedules.get(schedule);
  if (cached) return cached;
  const rows = schedule.map(row => ({...row, a: Date.parse(row.start), b: Date.parse(row.end)}))
    .filter(row => Number.isFinite(row.a) && Number.isFinite(row.b) && row.b > row.a)
    .sort((left, right) => left.a - right.a);
  let latest = -Infinity;
  for (const row of rows) {
    latest = Math.max(latest, row.b);
    row.latest = latest;
  }
  indexedSchedules.set(schedule, rows);
  return rows;
}

function firstOverlapping(rows, start) {
  let left = 0, right = rows.length;
  while (left < right) {
    const middle = Math.floor((left + right) / 2);
    if (rows[middle].latest <= start) left = middle + 1;
    else right = middle;
  }
  return left;
}

const melbourneClock = new Intl.DateTimeFormat('en-AU', {timeZone:'Australia/Melbourne', hour:'2-digit', minute:'2-digit', hourCycle:'h23'});
const GuideModel={
  slot:1800000,span:10800000,
  floor:time=>Math.floor(time/1800000)*1800000,
  scrollTarget(current,top,height,viewport){const padding=5;if(top<current+padding)return Math.max(0,top-padding);if(top+height>current+viewport-padding)return Math.max(0,top+height-viewport+padding);return current;},
  abcSlug(date=new Date()){
    const parts=melbourneClock.formatToParts(date);
    const minutes=Number(parts.find(p=>p.type==='hour').value)*60+Number(parts.find(p=>p.type==='minute').value);
    return minutes>=240&&minutes<1170?'abc_kids':'abc_family';
  },
  at(channel,time){
    const source=scheduleFor(channel);
    const row=source[firstOverlapping(source,time)];
    return row&&row.a<=time&&row.b>time?row:null;
  },
  rows(channel,start,end){
    const source=scheduleFor(channel);
    const result=[];let cursor=start;
    for(let i=firstOverlapping(source,start);i<source.length&&source[i].a<end;i++){
      const row=source[i];
      const left=Math.max(cursor,row.a,start),right=Math.min(row.b,end);if(right<=left)continue;
      if(left>cursor)result.push({a:cursor,b:left,title:'No programme information',gap:true});
      result.push({...row,clipA:left,clipB:right});cursor=right;
    }
    if(cursor<end)result.push({a:cursor,b:end,title:'No programme information',gap:true});
    return result.map(row=>({...row,left:((row.clipA??row.a)-start)/(end-start)*100,width:((row.clipB??row.b)-(row.clipA??row.a))/(end-start)*100,clipA:row.clipA??row.a,clipB:row.clipB??row.b}));
  },
  live:row=>!row.gap&&row.a<=Date.now()&&row.b>Date.now(),
  slug:name=>name.toLowerCase().replace(/[^a-z0-9]+/g,'_').replace(/^_|_$/g,'')
};
if(typeof module!=='undefined')module.exports=GuideModel;
