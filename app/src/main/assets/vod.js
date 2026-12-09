'use strict';
(()=>{
  let request=0,page=null,parents=[],parent='',focusedId='',shelfButtons=[],searchQuery='',classicTitle='',classicKind='';
  const catalogue=$('catalogue');
  const columns=()=>catalogue.dataset.sports==='true'?4:5;
  const episodesButton=$('vod-episodes'), movieButton=$('vod-play-movie'), resumeButton=$('vod-resume');
  const trailerButton=$('vod-trailer'),libraryButton=$('vod-library'),watchButton=$('vod-watch-state');
  const actions=[episodesButton,movieButton,resumeButton,trailerButton,libraryButton];
  episodesButton.dataset.id='view-episodes';
  movieButton.dataset.id='play-movie';
  resumeButton.dataset.id='resume-show';
  trailerButton.dataset.id='watch-trailer';
  libraryButton.dataset.id='my-library-action';
  watchButton.dataset.id='watch-status';
  let focusedEpisode=null;
  let librarySequence=0, selectPress=null, contextSelection=null, pendingContextAction=null;
  let calendarRefresh=0;
  let pendingSeasonNotice=null, pendingPresentation=null;
  const pendingLibrary=new Map();
  const selectHoldMs=550;
  actions.forEach(button=>{button.onfocus=()=>{focusedId=button.dataset.id;};});
  watchButton.onfocus=()=>{if(layout()==='movie')focusedId=watchButton.dataset.id;};
  window.catalogueMode=false;
  window.currentTab='all';
  const tabs=()=>[...document.querySelectorAll('nav button')].filter(button=>!button.hidden);
  const currentButton=()=>window.classicShell?.tabButton()||$(window.currentTab);
  const layout=()=>catalogue.dataset.presentation;
  const isList=()=>['list','seasons','episodes','calendar'].includes(layout());
  const shelfNamed=(page,name)=>page?.shelves.find(shelf=>shelf.title.toLowerCase()===name)?.items||[];

  function active(tab){
    window.currentTab=tab;
    catalogue.dataset.sports=String(tab.startsWith('sports-'));
    if(!window.classicShell)tabs().forEach(button=>button.setAttribute('aria-pressed',String(button===$(tab))));
  }
  function view(enabled){
    window.catalogueMode=enabled;
    document.body.classList[enabled?'add':'remove']('catalogue');
    catalogue.hidden=!enabled;
    TV.catalogueVisible(enabled);
    $('remote-hint').textContent=enabled?'↑ ↓ Collections · ← → Titles · OK Details / Play · Back Menu':'↑ ↓ Channels · ← → Programmes · OK Watch live · Back Menu · Menu Settings';
  }
  function hero(item){
    $('vod-title').textContent=item.title;
    $('vod-description').textContent=item.description||'';
    const image=$('vod-image');
    const showArtwork=['show','movie','episodes'].includes(layout());
    const source=showArtwork?item.image||'':'';
    const fallback=showArtwork&&item.fallbackImage!==source?item.fallbackImage||'':'';
    const key=source+'\n'+fallback;
    if(image.dataset.source===key)return;
    image.style.visibility='hidden';
    image.dataset.source=key;
    if(!source&&!fallback)return;
    const artwork=source?decodedImage(source):Promise.resolve(null);
    artwork.then(url=>url||(fallback&&image.dataset.source===key?decodedImage(fallback):null)).then(url=>{
      if(url&&image.dataset.source===key){
        image.src=url;
        image.style.visibility='visible';
      }
    });
  }
  function syncSearchForm(){
    const search=$('classic-search');
    if(search&&classicKind==='search')search.hidden=Boolean(parent);
  }
  function updateActions(data,mode){
    const seasons=mode==='show'?shelfNamed(data,'seasons'):[];
    const {movie,resume}=mediaActions(data,mode);
    episodesButton.hidden=!seasons.length;
    movieButton.hidden=!movie;
    resumeButton.hidden=!resume;
    trailerButton.hidden=mode!=='movie'||!data.trailer;
    libraryButton.hidden=!['show','movie'].includes(mode)||!data.libraryId;
    resumeButton.onclick=resume?()=>open(resume,resumeButton.dataset.id):null;
    movieButton.onclick=movie?()=>open(movie,movieButton.dataset.id):null;
    trailerButton.onclick=trailerButton.hidden?null:()=>TV.watchTrailer(data.trailer);
    if(!libraryButton.hidden)updateLibraryButton(data);
    $('vod-actions').hidden=actions.every(button=>button.hidden);
    focusedEpisode=null;
    updateWatchButton(mode==='movie'?data:null);
  }
  function mediaActions(data,mode){
    const movieChoices=mode==='movie'?shelfNamed(data,'watch'):[];
    const movie=movieChoices.find(item=>item.title==='Play Movie')||movieChoices.at(-1);
    const continueItem=mode==='show'?shelfNamed(data,'continue watching')[0]:movieChoices.length>1?movieChoices[0]:null;
    const resumeItem=['show','movie'].includes(mode)?data.resumeAction||continueItem:null;
    const resume=data?.watchState==='finished'||resumeItem?.watchState==='finished'?null:resumeItem;
    return {movie,resume};
  }
  const watchLabel=state=>state==='finished'?'Finished':state==='watched'?'Watched':'';
  function updateWatchButton(item){
    const id=item?.watchId, label=watchLabel(item?.watchState);
    watchButton.hidden=!id;
    watchButton.textContent=label?label+' · Change':'Watch Status';
    watchButton.onclick=id?()=>TV.watchOptions(id):null;
  }
  function showEpisodeMark(button,state){
    button.dataset.watchState=state||'';
    button.watchNote.textContent=watchLabel(state);
    button.watchNote.hidden=!button.watchNote.textContent;
  }
  function showSeasonProgress(button,item){
    if(!Number.isInteger(item.episodeCount)||item.episodeCount<=0)return;
    const watched=Math.max(0,Math.min(item.episodeCount,Number.isInteger(item.watchedCount)?item.watchedCount:0));
    const complete=watched===item.episodeCount;
    if(!button.seasonProgress){
      button.dataset.seasonProgress='true';
      button.seasonProgress=document.createElement('span');
      button.seasonProgress.className='vod-season-progress';
      button.seasonProgress.setAttribute('aria-hidden','true');
      button.append(button.seasonProgress);
    }
    button.seasonProgress.textContent=(complete?'Watched · ':'')+watched+'/'+item.episodeCount;
    button.setAttribute('aria-label',item.title+', '+watched+' of '+item.episodeCount+' episodes watched');
  }
  function updateLibraryButton(data){
    const state=data.libraryState;
    const pending=pendingLibrary.has(data.libraryId);
    libraryButton.setAttribute('aria-disabled',String(pending||state==='imported'));
    libraryButton.textContent=pending?'Saving…':state==='saved'?'Remove from My Library':
      state==='imported'?'In My Library':'Add to My Library';
    libraryButton.onclick=()=>changeLibrary(data.libraryId,state);
  }
  function changeLibrary(libraryId,state){
    if(!libraryId||pendingLibrary.has(libraryId)||state==='imported')return;
    const id=++librarySequence;
    pendingLibrary.set(libraryId,id);
    if(page?.libraryId===libraryId)updateLibraryButton(page);
    TV.setLibrary(libraryId,state!=='saved',id);
  }
  window.setLibraryResult=(id,libraryId,state,error)=>{
    if(pendingLibrary.get(libraryId)!==id)return;
    pendingLibrary.delete(libraryId);
    if(state){
      for(const data of [page,...parents.map(entry=>entry.page)]){
        if(data?.libraryId===libraryId)data.libraryState=state;
      }
      if(['library','movies','shows'].includes(window.currentTab)){
        const ancestor=parents.find(entry=>!entry.parent);
        if(ancestor)ancestor.page=null;
        else if(window.catalogueMode&&!parent&&window.currentTab==='library')load();
      }
    }
    if(page?.libraryId===libraryId)updateLibraryButton(page);
    if(error||page?.libraryId===libraryId)$('vod-status').textContent=error||'';
  };
  window.setWatchStatus=(id,state,error)=>{
    const item=layout()==='episodes'?focusedEpisode:page;
    if(item?.watchId===id)$('vod-status').textContent=error||'';
    if(error||!id)return;
    let episodeChanged=false;
    for(const data of [page,...parents.map(entry=>entry.page)]){
      if(!data)continue;
      if(data.watchId===id)data.watchState=state;
      if(data.resumeAction?.watchId===id)data.resumeAction.watchState=state;
      for(const shelf of data.shelves){
        for(const title of shelf.items)if(title.watchId===id){
          title.watchState=state;
          if(shelf.title.toLowerCase()==='episodes')episodeChanged=true;
        }
      }
    }
    if(episodeChanged){
      for(const ancestor of parents)if(shelfNamed(ancestor.page,'seasons').length)ancestor.page=null;
    }
    if(['continue','library','movies','shows'].includes(window.currentTab)){
      const ancestor=parents.find(entry=>!entry.parent);
      if(ancestor)ancestor.page=null;
    }
    if(!window.catalogueMode)return;
    if(layout()==='movie'&&page?.watchId===id)updateActions(page,'movie');
    if(layout()==='show'&&page?.resumeAction?.watchId===id)updateActions(page,'show');
    if(layout()==='episodes'){
      for(const button of shelfButtons.flat())if(button.dataset.watchId===id)showEpisodeMark(button,state);
      if(focusedEpisode?.watchId===id)updateWatchButton(focusedEpisode);
    }
  };
  window.episodeWatchChanged=()=>{
    if(!window.catalogueMode||catalogue.dataset.sports==='true')return;
    for(const ancestor of parents){
      if(!ancestor.parent||shelfNamed(ancestor.page,'seasons').length||shelfNamed(ancestor.page,'episodes').length)
        ancestor.page=null;
    }
    if(!parent||shelfNamed(page,'seasons').length||shelfNamed(page,'episodes').length)
      load(false,layout());
  };
  function load(force=false,mode=''){
    const id=++request;
    pendingPresentation=mode==='seasons'?{id,mode}:null;
    $('vod-status').textContent='Loading…';
    $('vod-shelves').replaceChildren();
    updateActions();
    syncSearchForm();
    shelfButtons=[];
    page=null;
    if(window.currentTab==='search'&&!parent)TV.search(searchQuery,id);
    else TV.browse(window.currentTab,parent,id,force);
  }
  function resetPath(){
    selectPress=null;
    contextSelection=null;
    pendingContextAction=null;
    pendingSeasonNotice=null;
    pendingPresentation=null;
    parents=[];
    parent='';
    focusedId='';
  }
  function category(tab){
    resetPath();
    classicKind='';
    view(true);
    active(tab);
    catalogue.dataset.presentation='gallery';
    hero({title:$(tab).textContent});
    $('vod-breadcrumb').textContent='ON DEMAND';
    load();
    $(tab).focus({preventScroll:true});
  }
  window.openClassicCatalogue=(kind,title,query='')=>{
    classicKind=kind;classicTitle=title;searchQuery=query;
    resetPath();
    catalogue.dataset.presentation=kind==='search'?'search':'gallery';
    view(true);
    active(kind);
    $('vod-breadcrumb').textContent=title;
    hero({title});
    load();
  };
  window.closeClassicCatalogue=()=>{request++;view(false);resetPath();};
  $('movies').onclick=()=>category('movies');
  $('shows').onclick=()=>category('shows');
  window.reloadVod=()=>{if(window.catalogueMode){resetPath();load();}};
  window.refreshSportsCalendar=()=>{
    if(!window.catalogueMode||window.currentTab!=='sports-calendar')return;
    for(const entry of parents)entry.page=null;
    calendarRefresh=++request;
    TV.browse(window.currentTab,parent,calendarRefresh,false);
  };
  $('search').onclick=()=>TV.searchDialog();
  window.openSearch=query=>{
    searchQuery=query;
    resetPath();
    view(true);
    active('search');
    catalogue.dataset.presentation='search';
    hero({title:'Search: '+query});
    $('vod-breadcrumb').textContent='SEARCH';
    load();
    $('search').focus({preventScroll:true});
  };
  $('all').onclick=()=>{request++;view(false);active('all');window.showLiveGuide();};
  $('refresh').onclick=()=>{if(window.catalogueMode)load(true);else TV.refresh();};

  const guideBack=window.backToMenu;
  window.backToMenu=()=>{
    if(!window.catalogueMode)return window.classicShell?window.classicShell.back():guideBack();
    if(parents.length){
      const previous=parents.pop();
      request++;
      parent=previous.parent;
      focusedId=previous.focus;
      if(previous.page)drawPage(previous.page,previous.layout);
      else load(false,previous.layout);
      return true;
    }
    if(window.classicShell)return window.classicShell.back();
    if(tabs().includes(document.activeElement))return false;
    currentButton().focus({preventScroll:true});
    return true;
  };

  function rememberPage(focus){
    parents.push({parent,focus,page,layout:layout()});
    focusedId='';
  }
  function open(item,focus=item.id){
    if(item.playable){
      focusedId=focus;
      TV.vodPlay(item.id);
      return;
    }
    rememberPage(focus);
    parent=item.id;
    load();
  }
  function mediaKind(item){
    if(layout()==='list')return item.playable?'source':'';
    if(layout()==='episodes')return 'episode';
    if(layout()==='seasons')return 'season';
    const type=String(item.type||'').toLowerCase();
    if(type==='movie')return 'movie';
    if(type==='series'||type==='show')return 'show';
    if(type==='episode')return 'episode';
    return item.playable?'source':'';
  }
  function openCard(item,focus=item.id){
    if(mediaKind(item)!=='movie'||!item.playable){
      open(item,focus);
      return;
    }
    // Direct movie entries still open a synopsis before their playback action.
    rememberPage(focus);
    parent=item.id;
    const resumeAction=item.position>0&&item.watchState!=='finished'?item:null;
    drawPage({...item,kind:'movie',resumeAction,shelves:[{title:'Watch',items:[{...item,title:'Play Movie'}]}]},'movie');
  }
  function contextAt(button){
    if(!window.catalogueMode||catalogue.dataset.sports==='true'||!page||!button||!TV.vodContext)return null;
    const mode=layout();
    const seasons=mode==='show'&&button===episodesButton?shelfNamed(page,'seasons'):[];
    const singleSeason=seasons.length===1?seasons[0]:null;
    const item=singleSeason||button.contextItem||(mode==='episodes'&&button===watchButton?focusedEpisode:null);
    if(!item&&!actions.includes(button)&&button!==watchButton)return null;
    const kind=singleSeason?'season':item?mediaKind(item):mode;
    if(!['movie','show','season','episode','source'].includes(kind))return null;
    const id=item?.id||parent;
    if(!id)return null;
    const target=item||page;
    const {movie,resume}=item?{}:mediaActions(page,mode);
    const detailId=item&&['movie','show'].includes(kind)?item.detailId||id:'';
    const playId=item&&(item.playable||kind==='episode')?id:movie?.id||'';
    const hasResume=Boolean(resume||((target.position||0)>0&&target.watchState!=='finished'));
    const payload={id,title:target.title||'',pageKind:kind,detailId,playId,
      resumeId:resume?.id||'',episodesId:!item&&mode==='show'?shelfNamed(page,'seasons')[0]?.id||'':'',
      trailer:target.trailer||'',watchId:target.watchId||'',watchState:target.watchState||'',
      libraryId:target.libraryId||'',libraryState:target.libraryState||'',hasResume};
    return {item,payload,button,request,focus:button.dataset.id};
  }
  function showContext(selection){
    contextSelection=selection;
    TV.vodContext(JSON.stringify(selection.payload));
  }
  const contextControl=action=>({play:movieButton,resume:resumeButton,episodes:episodesButton,trailer:trailerButton})[action];
  function activateContextControl(action){
    const button=contextControl(action);
    if(button&&!button.hidden)button.onclick?.();
  }
  window.selectVodContext=(action,libraryId,libraryState)=>{
    const selected=contextSelection;
    contextSelection=null;
    if(!selected||!window.catalogueMode||selected.request!==request)return;
    if(action==='library'){
      changeLibrary(libraryId,libraryState);
      return;
    }
    const {item,payload,focus}=selected;
    if(!item){
      activateContextControl(action);
      return;
    }
    if(action==='episodes'&&payload.pageKind==='season')open(item,focus);
    else if(action==='details')openCard(item,focus);
    else if((action==='play'||action==='resume'&&payload.pageKind==='episode')&&payload.playId)open(item,focus);
    else if(contextControl(action)&&payload.detailId){
      if(item.playable){
        openCard(item,focus);
        activateContextControl(action);
      }else{
        pendingContextAction={action,request:request+1};
        open({id:payload.detailId},focus);
      }
    }
  };
  window.resumeRemoved=(id,error)=>{
    if(!window.catalogueMode)return;
    if(error){
      $('vod-status').textContent=error;
      return;
    }
    if(contextSelection?.payload.id===id)contextSelection=null;
    for(const ancestor of parents)ancestor.page=null;
    load();
  };
  window.seasonWatchResult=(id,count,error)=>{
    if(!window.catalogueMode)return;
    const selected=contextSelection;
    const isCurrentSeason=selected?.request===request&&selected.payload.pageKind==='season'&&selected.payload.id===id;
    if(isCurrentSeason)contextSelection=null;
    if(error){
      if(isCurrentSeason||parent===id)$('vod-status').textContent=error;
      return;
    }
    for(const data of [page,...parents.map(entry=>entry.page)]){
      const season=shelfNamed(data,'seasons').find(title=>title.id===id);
      if(season){
        season.watchedCount=count;
        season.episodeCount=count;
        season.watchState='watched';
      }
    }
    if(layout()==='seasons'){
      for(const button of shelfButtons.flat())if(button.dataset.id===id)showSeasonProgress(button,button.contextItem);
    }
    for(const ancestor of parents)if(ancestor.parent===id)ancestor.page=null;
    const notice=`Marked ${count} ${count===1?'episode':'episodes'} as watched.`;
    if(parent===id){
      pendingSeasonNotice={request:request+1,notice};
      load();
    }else if(isCurrentSeason)$('vod-status').textContent=notice;
  };
  const isSelect=event=>['Enter',' ','Accept','Select'].includes(event.key);
  document.addEventListener('keydown',event=>{
    if(!isSelect(event))return;
    const selected=contextAt(document.activeElement);
    if(!selected)return;
    event.preventDefault();
    if(!event.repeat&&!selectPress)selectPress={selected,started:event.timeStamp??performance.now()};
  });
  document.addEventListener('keyup',event=>{
    if(!isSelect(event)||!selectPress)return;
    const {selected,started}=selectPress;
    selectPress=null;
    event.preventDefault();
    if(!window.catalogueMode||selected.request!==request||selected.button!==document.activeElement)return;
    if((event.timeStamp??performance.now())-started>=selectHoldMs)showContext(selected);
    else selected.button.onclick?.();
  });
  document.addEventListener('contextmenu',event=>{
    const selected=contextAt(event.target?.closest?.('button')||document.activeElement);
    if(!selected)return;
    event.preventDefault();
    if(!selectPress)showContext(selected);
  });

  episodesButton.onclick=()=>{
    const seasons=shelfNamed(page,'seasons');
    if(seasons.length===1)open(seasons[0],episodesButton.dataset.id);
    else if(seasons.length>1){
      rememberPage(episodesButton.dataset.id);
      drawPage(page,'seasons');
    }
  };

  function card(item,r,c){
    const button=document.createElement('button');
    button.className='vod-card';
    button.contextItem=item;
    Object.assign(button.dataset,{shelf:r,card:c,id:item.id});
    if(!isList()){
      const image=document.createElement('img');
      image.alt='';
      image.style.visibility='hidden';
      const source=item.image||item.fallbackImage;
      if(source){
        image.loading='lazy';
        image.decoding='async';
        image.onload=()=>{image.style.visibility='visible';};
        image.onerror=()=>{
          image.style.visibility='hidden';
          if(item.fallbackImage&&item.fallbackImage!==source){
            image.onerror=null;
            image.src=item.fallbackImage;
          }
        };
        image.src=source;
      }
      button.append(image);
    }
    const label=document.createElement('span');
    label.textContent=item.title;
    button.append(label);
    if(layout()==='calendar'&&item.subtitle){
      const subtitle=document.createElement('span');
      subtitle.className='vod-calendar-meta';
      subtitle.textContent=item.subtitle;
      button.setAttribute('aria-label',item.title+', '+item.subtitle);
      button.append(subtitle);
    }
    if(layout()==='seasons')showSeasonProgress(button,item);
    if(layout()==='episodes'&&item.watchId){
      button.dataset.watchId=item.watchId;
      button.watchNote=document.createElement('small');
      button.watchNote.className='vod-watch-note';
      button.append(button.watchNote);
      showEpisodeMark(button,item.watchState);
    }
    if(item.duration>0&&item.position>0){
      const progress=document.createElement('progress');
      progress.max=item.duration;
      progress.value=item.position;
      progress.setAttribute('aria-label','Playback progress');
      button.append(progress);
      const remaining=document.createElement('small');
      remaining.textContent=Math.max(1,Math.ceil((item.duration-item.position)/60000))+' min left';
      button.append(remaining);
    }
    button.onfocus=()=>{
      focusedId=item.id;
      if(layout()==='episodes'){
        focusedEpisode=item;
        updateWatchButton(item);
      }
      hero(item);
      button.scrollIntoView({block:'nearest',inline:'nearest',behavior:'auto'});
      const more=shelfButtons[r].at(-1);
      if(isList()&&c>=shelfButtons[r].length-4&&more?.loadMore)more.loadMore();
    };
    button.onclick=()=>openCard(item);
    return button;
  }
  function displayedShelves(){
    if(['show','movie'].includes(layout()))return [];
    if(layout()==='seasons')return page.shelves.filter(shelf=>shelf.title.toLowerCase()==='seasons');
    return page.shelves;
  }
  function render(){
    $('vod-shelves').replaceChildren();
    shelfButtons=[];
    displayedShelves().forEach((shelf,r)=>{
      const section=document.createElement('section'),heading=document.createElement('h2');
      heading.textContent=shelf.title;
      const track=document.createElement('div');
      track.className='vod-track';
      section.append(heading,track);
      $('vod-shelves').append(section);
      const row=shelfButtons[r]=[];
      let shown=0;
      const batch=isList()?24:columns()*3;
      const append=()=>{
        const end=Math.min(shown+batch,shelf.items.length);
        for(;shown<end;shown++){
          const button=card(shelf.items[shown],r,shown);
          row.push(button);
          track.append(button);
        }
        if(shown===shelf.items.length)return;
        const more=document.createElement('button');
        more.className='vod-card vod-more';
        more.textContent=layout()==='episodes'?'More episodes':layout()==='calendar'?'Show more':'More titles';
        Object.assign(more.dataset,{shelf:r,card:shown});
        row.push(more);
        track.append(more);
        more.loadMore=()=>{
          row.pop();
          more.remove();
          const next=shown;
          append();
          return row[next];
        };
        more.onclick=()=>more.loadMore()?.focus({preventScroll:true});
        more.onfocus=()=>{
          if(layout()==='episodes'){
            focusedEpisode=null;
            updateWatchButton(null);
          }
        };
      };
      append();
    });
  }

  function presentation(data){
    if(data.kind==='sports-calendar')return 'calendar';
    if(data.kind==='sports-calendar-details')return 'calendar-details';
    if(shelfNamed(data,'episodes').length)return 'episodes';
    if(data.kind==='series'||shelfNamed(data,'seasons').length)return 'show';
    if(data.kind==='movie')return 'movie';
    if(data.shelves.some(shelf=>/^(Watch|Choose a source|Sources)$/i.test(shelf.title)))return 'list';
    return window.currentTab==='search'&&!parent?'search':'gallery';
  }
  function drawPage(data,mode=presentation(data),animate=true){
    page=data;
    catalogue.dataset.presentation=mode;
    catalogue.dataset.browseBySport=String(!parent&&window.currentTab.startsWith('sports-')&&shelfNamed(data,'browse by sport').length>0);
    syncSearchForm();
    if(window.classicShell){
      const series=parents.slice().reverse().find(entry=>entry.layout==='show')?.page?.title;
      $('vod-breadcrumb').textContent=mode==='seasons'?data.title+' / Seasons':
        mode==='episodes'&&series?series+' / '+data.title:
        data.episode?data.title+' / '+data.episode:parent?data.title:classicTitle;
    }else $('vod-breadcrumb').textContent=[ $(window.currentTab).textContent,...(parent?[data.title]:[]) ].join(' / ');
    updateActions(data,mode);
    $('vod-status').textContent=data.warning||(data.shelves.length||mode==='calendar-details'?'':'No titles available.');
    hero(data);
    render();
    if(animate&&window.classicShell)animateSurface($('vod-shelves'));
    if(parent||focusedId||window.classicShell)window.restoreVodFocus();
  }
  window.setVod=(id,data,error)=>{
    if(id!==request||!window.catalogueMode)return;
    const updatingCalendar=id===calendarRefresh&&page!==null;
    const seasonNotice=pendingSeasonNotice?.request===id?pendingSeasonNotice.notice:'';
    const mode=pendingPresentation?.id===id?pendingPresentation.mode:null;
    pendingSeasonNotice=null;
    pendingPresentation=null;
    if(error){
      if(updatingCalendar)return;
      if(pendingContextAction?.request===id)pendingContextAction=null;
      $('vod-status').textContent=error;
      currentButton().focus({preventScroll:true});
      return;
    }
    if(window.classicShell&&!parent){
      const filter=window.classicShell.searchFilter;
      if(classicKind==='search')data.shelves=data.shelves.filter(shelf=>shelf.title!=='Sport')
        .map(shelf=>({...shelf,items:shelf.items.filter(item=>filter==='all'||item.type===filter)}))
        .filter(shelf=>shelf.items.length);
    }
    if(updatingCalendar&&JSON.stringify(data)===JSON.stringify(page))return;
    const keepMenuFocus=updatingCalendar&&document.activeElement===currentButton();
    drawPage(data,mode&&shelfNamed(data,'seasons').length?mode:presentation(data),!updatingCalendar);
    if(keepMenuFocus)currentButton().focus({preventScroll:true});
    if(seasonNotice)$('vod-status').textContent=seasonNotice;
    if(pendingContextAction?.request===id){
      const {action}=pendingContextAction;
      pendingContextAction=null;
      activateContextControl(action);
    }
  };
  window.updateContinueWatching=(id,data)=>{
    if(id!==request||!window.catalogueMode||parent||window.currentTab!=='continue')return;
    if(selectPress||contextSelection)return;
    const keepMenuFocus=document.activeElement===currentButton();
    drawPage(data,presentation(data),false);
    if(keepMenuFocus)currentButton().focus({preventScroll:true});
  };
  window.restoreVodFocus=()=>{
    const wanted=focusedId;
    const visibleActions=[...actions,...(layout()==='movie'?[watchButton]:[])].filter(button=>!button.hidden);
    let target=visibleActions.find(button=>button.dataset.id===wanted)||
      shelfButtons.flat().find(button=>button.dataset.id===wanted);
    if(!target&&wanted&&page){
      const row=displayedShelves().findIndex(shelf=>shelf.items.some(item=>item.id===wanted));
      if(row>=0){
        let more=shelfButtons[row].at(-1);
        while(more?.loadMore){
          more.loadMore();
          target=shelfButtons[row].find(button=>button.dataset.id===wanted);
          if(target)break;
          more=shelfButtons[row].at(-1);
        }
      }
    }
    if(!target&&layout()==='seasons'){
      const regular=shelfNamed(page,'seasons').findIndex(item=>/^Season [1-9]/i.test(item.title));
      if(regular>=0)target=shelfButtons[0]?.[regular];
    }
    (target||visibleActions[0]||shelfButtons.flat()[0]||currentButton()).focus({preventScroll:true});
  };

  document.addEventListener('keydown',event=>{
    if(!window.catalogueMode||!event.key.startsWith('Arrow')||event.target?.matches?.('input'))return;
    const focused=document.activeElement,nav=tabs(),tab=nav.indexOf(focused);
    if(tab>=0){
      event.preventDefault();
      if(event.key==='ArrowDown')window.restoreVodFocus();
      else if(event.key==='ArrowLeft'||event.key==='ArrowRight'){
        nav[Math.max(0,Math.min(nav.length-1,tab+(event.key==='ArrowRight'?1:-1)))].focus({preventScroll:true});
      }
      return;
    }
    if(focused===watchButton){
      event.preventDefault();
      if(layout()==='episodes'){
        if(event.key==='ArrowLeft'||event.key==='ArrowUp'||event.key==='ArrowDown'){
          shelfButtons.flat().find(button=>button.dataset.id===focusedEpisode?.id)?.focus({preventScroll:true});
        }
      }else if(event.key==='ArrowUp'||event.key==='ArrowLeft'){
        (actions.find(button=>!button.hidden)||currentButton()).focus({preventScroll:true});
      }
      return;
    }
    if(actions.includes(focused)){
      event.preventDefault();
      if(event.key==='ArrowUp')currentButton().focus({preventScroll:true});
      if(event.key==='ArrowDown'&&!watchButton.hidden)watchButton.focus({preventScroll:true});
      const visible=actions.filter(button=>!button.hidden),column=visible.indexOf(focused);
      if(event.key==='ArrowRight')visible[column+1]?.focus();
      if(event.key==='ArrowLeft')visible[column-1]?.focus();
      return;
    }
    const r=Number(focused?.dataset.shelf),c=Number(focused?.dataset.card);
    const row=shelfButtons[r];
    if(!row)return;
    event.preventDefault();
    const width=isList()?1:columns();
    const column=c%width;
    if(event.key==='ArrowLeft'||event.key==='ArrowRight'){
      if(event.key==='ArrowRight'&&layout()==='episodes'&&!watchButton.hidden)watchButton.focus({preventScroll:true});
      const next=event.key==='ArrowLeft'?c-1:c+1;
      if(next>=0&&width>1&&Math.floor(next/width)===Math.floor(c/width))row[next]?.focus({preventScroll:true});
      return;
    }
    const down=event.key==='ArrowDown';
    const start=c-column+(down?width:-width);
    if(start>=0&&start<row.length){
      row[Math.min(start+column,row.length-1)].focus({preventScroll:true});
      return;
    }
    const adjacent=shelfButtons[r+(down?1:-1)];
    if(adjacent?.length){
      const adjacentStart=down?0:Math.floor((adjacent.length-1)/width)*width;
      adjacent[Math.min(adjacentStart+column,adjacent.length-1)].focus({preventScroll:true});
    }else if(!down)currentButton().focus({preventScroll:true});
  });
})();
