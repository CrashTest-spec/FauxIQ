'use strict';
(() => {
  const frame = $('classic-frame');
  const menu = $('classic-menu');
  const heading = $('classic-heading');
  const guide = frame.querySelector('.guide');
  const info = frame.querySelector('.summary');
  const tabButtons = [...frame.querySelectorAll('nav button')];
  const appsTab = tabButtons.indexOf($('apps'));
  const categories = ['ALL CHANNELS', 'ENTERTAINMENT', 'MOVIES', 'SPORT', 'NEWS & DOCUMENTARIES', 'KIDS', 'MUSIC & RADIO', 'SPECIALIST'];
  const boxOffice = ['CONTINUE WATCHING', 'MY LIBRARY', 'MOVIES', 'TV SHOWS', 'SEARCH'];
  const extra = ['SYSTEM SETUP', 'NEWS', 'WEATHER', 'FOX SPORTS NEWS', 'PLAY STORE'];
  const extraActions = ['', 'news', 'weather', 'fox-sports', 'play-store'];
  const sports = ['LIVE CHANNELS', 'REPLAYS BY SPORT', 'SPORTS SHOWS', 'SPORTS CALENDAR'];
  const setup = ['ACCOUNTS', 'REGION', 'REFRESH CHANNELS', 'PICTURE SETTINGS', 'AUDIO & LANGUAGE', 'PARENTAL CONTROL', 'SYSTEM DETAILS', 'REMOTE CONTROL', 'STORAGE', 'SET AS DEFAULT LAUNCHER', 'HOME BUTTON', 'CONNECTION', 'MINI PLAYER', 'APP UPDATES'];
  const setupActions = ['', '', '', 'picture', 'audio', 'parental', 'system', 'remote', 'storage', 'home', 'home-button', 'connection', 'mini-player', 'app-updates'];
  const accountRows = ['BOX OFFICE ACCOUNT', 'HUBBL ACCOUNT', 'SYNC BOX OFFICE ADD-ONS', 'SIGN OUT OF BOX OFFICE', 'SIGN OUT OF HUBBL', 'SBS ON DEMAND'];
  const regions = ['Melbourne', 'Sydney', 'Brisbane', 'Adelaide', 'Perth', 'Darwin', 'Canberra', 'Hobart'];
  const rowsByTab = [categories, boxOffice, extra, sports];
  const titleByTab = ['', 'Box Office', '', 'Sports'];
  let currentTab = 0, menuKind = 'home', currentRow = 0, category = 0;
  let rememberedHomeTab = '';
  let guideBefore = null;
  let menuOptions = null, menuLineup = null, menuFirst = -1, selectedMenuButton = null;
  let resizeQueued = false, viewportLayout = '';

  const appsScreen = $('classic-apps');
  const appsGrid = $('classic-app-grid');
  const appsSort = $('classic-app-sort');
  const appsStatus = $('classic-app-status');
  const appsRetry = $('classic-app-retry');
  const appsHistory = $('classic-app-history');
  const appsToggle = $('classic-app-toggle');
  const appsFolderBack = $('classic-app-folder-back');
  const appsNewFolder = $('classic-app-new-folder');
  const appColumns = 7;
  const appSorts = [['name', 'Name'], ['recent', 'Last Used'], ['newest', 'Newest']];
  const appSelections = new Map();
  const appSelection = () => {
    const key = showHiddenApps ? 'hidden' : appFolder || 'all';
    if (!appSelections.has(key)) appSelections.set(key, {id: '', index: 0});
    return appSelections.get(key);
  };
  const appSelectHoldMs = 550;
  const isAppSelect = event => ['Enter', ' ', 'Accept', 'Select'].includes(event.key);
  let activeAppSort = 'name', appsRequest = 0, lockedApps = false, nextAppFocus = '';
  let showHiddenApps = false, hiddenAppCount = 0, appSelectPress = null;
  let appFolder = '', appLayout = null;

  const sortButtons = appSorts.map(([key, label]) => {
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = label;
    button.dataset.appSort = key;
    button.setAttribute('aria-pressed', String(key === activeAppSort));
    button.onclick = () => loadApps(key, 'sort');
    return button;
  });
  appsSort.append(...sortButtons);
  appsHistory.onclick = () => TV.appUsageSettings?.();
  appsToggle.onclick = () => {
    rememberTab(appsTab);
    changeAppsView(!showHiddenApps);
  };
  appsFolderBack.onclick = () => openAppFolder('');
  appsNewFolder.onclick = () => TV.createAppFolder?.();
  appsRetry.onclick = () => {
    lockedApps = false;
    loadApps('', 'app');
  };

  const channelView = document.createElement('section');
  channelView.id = 'classic-channel-view';
  channelView.hidden = true;
  frame.append(channelView);

  function resize() {
    // The keyboard can shorten the visual viewport independently of the TV layout.
    const width=document.documentElement.clientWidth;
    const height=document.documentElement.clientHeight;
    const next=width+','+height;
    if(next===viewportLayout)return;
    viewportLayout=next;
    frame.style.left=width/2+'px';
    frame.style.top=height/2+'px';
    frame.style.setProperty('--classic-scale', String(Math.min(width/1024,height/576)));
  }
  function queueResize(){
    if(resizeQueued)return;
    resizeQueued=true;
    requestAnimationFrame(()=>{resizeQueued=false;resize();});
  }

  function drawRibbons() {
    const c = $('classic-background').getContext('2d');
    c.strokeStyle = 'rgba(6,59,110,.20)'; c.lineWidth = 70;
    c.beginPath(); c.moveTo(-100,240); c.bezierCurveTo(190,570,620,270,1150,550); c.stroke();
    c.strokeStyle = 'rgba(157,219,240,.18)'; c.lineWidth = 95;
    c.beginPath(); c.moveTo(-40,420); c.bezierCurveTo(350,230,680,570,1100,270); c.stroke();
    c.strokeStyle = 'rgba(4,55,109,.22)'; c.lineWidth = 8;
    for (let i = 0; i < 4; i++) {
      c.beginPath(); c.moveTo(430+i*30,580); c.bezierCurveTo(430+i*30,390,600+i*30,300,1030,320); c.stroke();
    }
  }

  function drawTab(button, i) {
    const c = button.querySelector('canvas').getContext('2d');
    c.strokeStyle = '#b5c8ed'; c.lineWidth = 2; c.beginPath();
    if (i === 0) {
      c.moveTo(22,38); c.lineTo(4,31); c.lineTo(4,9); c.lineTo(22,16); c.lineTo(40,9); c.lineTo(40,31); c.lineTo(22,38); c.lineTo(22,16);
      c.moveTo(10,6); c.lineTo(22,11); c.lineTo(34,3); c.lineTo(40,9);
    } else if (i === 1) {
      c.moveTo(5,18); c.lineTo(30,3); c.lineTo(39,17); c.quadraticCurveTo(30,23,38,28); c.lineTo(14,42); c.lineTo(5,29); c.quadraticCurveTo(13,24,5,18);
    } else if (i === 2) {
      c.arc(22,23,8,0,Math.PI*2);
      for (let j = 0; j < 4; j++) {
        c.save(); c.translate(22,23); c.rotate(j*Math.PI/2); c.moveTo(-5,-15); c.lineTo(0,-22); c.lineTo(5,-15); c.closePath(); c.restore();
      }
    } else if (i === appsTab) {
      for (const x of [8,25]) {
        for (const y of [9,26]) c.rect(x,y,11,11);
      }
    } else {
      c.arc(22,23,19,0,Math.PI*2); c.moveTo(22,4); c.bezierCurveTo(7,14,7,32,22,42);
      c.moveTo(22,4); c.bezierCurveTo(37,14,37,32,22,42); c.moveTo(3,23); c.lineTo(41,23);
    }
    c.stroke();
  }

  function channelGroup(c) {
    const name = c.name.toLowerCase().replace(/[^a-z0-9]/g, '');
    const n = Number(c.number) || 0;
    if (c.provider === 'kayo' || (n >= 500 && n < 600)) return 3;
    if ((n >= 600 && n < 700) || /news|cnn|msnow|cnbc|bloomberg|aljazeera|cgtn|nhkworld/.test(name)) return 4;
    if ((n >= 400 && n < 500) || /movie|cinema|aussieclassics/.test(name)) return 2;
    if (/sport|espn|cricket|footy|league|racingcom/.test(name)) return 3;
    if ((n >= 700 && n < 800) || /^(abckidsfamily|abckids|abcfamily|abcentertains|9go|nickelodeon|dreamworks)$/.test(name)) return 5;
    if ((n >= 800 && n < 900) || /^(kids|trending|club|retro|cmc|max|australianplayed)$/.test(name)) return 6;
    if (/^(realhistory|discoverychannel|animalplanet|discoveryturbo|docplay|outdoor24)$/.test(name)) return 4;
    if (/shopping|^(tvsn|good|extratv)$/.test(name)) return 7;
    return 1;
  }

  function chooseTitle(text) {
    heading.textContent = text;
    heading.hidden = text === '';
  }

  function currentOptions() {
    if (menuKind === 'setup') return setup;
    if (menuKind === 'accounts') return accountRows;
    if (menuKind === 'regions') return regions;
    return rowsByTab[currentTab];
  }

  function screen(name, title) {
    const changed=frame.dataset.screen!==name;
    frame.dataset.screen = name;
    if(changed) TV.guideSurface?.(name==='guide');
    guide.hidden = name !== 'guide';
    menu.hidden = name !== 'menu';
    appsScreen.hidden = name !== 'apps';
    info.hidden = name !== 'info';
    channelView.hidden = name !== 'channel';
    $('classic-signature').hidden = name !== 'menu' || menuKind !== 'home';
    chooseTitle(title);
    if(changed){
      const surface=({guide,menu,info,apps:appsScreen,channel:channelView})[name];
      if(surface)animateSurface(surface);
    }
  }

  function span(className, text = '') {
    const element = document.createElement('span');
    element.className = className;
    element.textContent = text;
    return element;
  }

  function renderMenu(focus = false) {
    if (menu.hidden) return;
    const position = currentRow;
    const first = Math.floor(position / 8) * 8;
    const options = currentOptions();
    const lineup = currentTab === 0 && menuKind === 'home' ? channels : null;
    const wasFocused = menu.contains(document.activeElement);
    if (menuOptions===options && menuLineup===lineup && menuFirst===first) {
      if(focus)menu.children[position-first]?.focus({preventScroll:true});
      return;
    }
    const optionsChanged=menuOptions!==options||menuFirst!==first;
    menuOptions=options;menuLineup=lineup;menuFirst=first;
    selectedMenuButton=null;
    const groups=lineup?Array.from({length:categories.length},()=>({count:0,logos:[]})):null;
    if(groups){
      lineup.forEach((channel,index)=>{
        for(const group of [groups[0],groups[channelGroup(channel)]]){
          group.count++;
          if(group.logos.length<3&&(channel.logo||channel.app_logo))group.logos.push(index);
        }
      });
    }
    const buttons=options.slice(first, first + 8).map((name, offset) => {
      const index = first + offset;
      const row = document.createElement('button');
      row.append(span('classic-number', String(index + 1)), span('classic-label', name));
      if (groups) {
        const images = span('classic-logos');
        for (const channelIndex of groups[index].logos) {
          const image = document.createElement('img');
          image.dataset.channel=channelIndex;
          images.append(image);
          logo(image, lineup[channelIndex]);
        }
        row.append(images, span('classic-count', String(groups[index].count)));
      }
      row.dataset.classicRow = String(index);
      row.setAttribute('aria-current', String(index === position));
      if(index===position)selectedMenuButton=row;
      row.onclick = () => activate(index);
      row.onfocus = () => {
        currentRow = index;
        if(selectedMenuButton!==row){
          selectedMenuButton?.setAttribute('aria-current','false');
          row.setAttribute('aria-current','true');
          selectedMenuButton=row;
        }
      };
      return row;
    });
    menu.replaceChildren(...buttons);
    if(optionsChanged)animateSurface(menu);
    const countRows = Math.min(options.length - first, 8);
    $('message').style.top = (183 + countRows * 27 + Math.max(0, countRows - 1) * 3 + 15) + 'px';
    if (focus || wasFocused) menu.children[position - first]?.focus({preventScroll: true});
  }

  function activeAppSortButton() {
    return sortButtons.find(button => button.dataset.appSort === activeAppSort);
  }

  function focusApp() {
    const {id, index} = appSelection();
    const target = [...appsGrid.children].find(button => button.dataset.app === id) ||
      appsGrid.children[Math.min(index, appsGrid.children.length - 1)] ||
      (!appsRetry.hidden ? appsRetry : showHiddenApps ? appsToggle : appFolder ? appsFolderBack : activeAppSortButton());
    target?.focus({preventScroll:true});
  }

  function updateAppsToggle() {
    appsToggle.hidden = lockedApps || Boolean(appFolder) || (!showHiddenApps && hiddenAppCount === 0);
    appsToggle.textContent = showHiddenApps ? 'All Apps' : 'Hidden Apps';
    appsFolderBack.hidden = lockedApps || !appFolder;
    appsNewFolder.hidden = lockedApps || showHiddenApps || Boolean(appFolder) || !TV.createAppFolder;
    const folder = appLayout?.folders.find(entry => entry.id === appFolder);
    const label = folder?.name || (showHiddenApps ? 'Hidden apps' : 'Installed apps');
    appsGrid.setAttribute('aria-label', label);
    appsScreen.dataset.folder = String(Boolean(folder));
    chooseTitle(folder?.name || '');
  }

  function changeAppsView(showHidden) {
    showHiddenApps = showHidden;
    appFolder = '';
    appLayout = null;
    appsGrid.replaceChildren();
    updateAppsToggle();
    (appsToggle.hidden ? activeAppSortButton() : appsToggle).focus({preventScroll:true});
    loadApps('', '');
  }

  function openAppFolder(id) {
    if (id && (lockedApps || !appLayout?.folders.some(folder => folder.id === id))) return;
    appFolder = id;
    appSelectPress = null;
    appsGrid.scrollTop = 0;
    renderInstalledApps();
    focusApp();
  }

  function loadApps(sort, focus) {
    const request = ++appsRequest;
    appSelectPress = null;
    appsGrid.setAttribute('aria-busy', 'true');
    appsStatus.textContent = 'Loading apps…';
    appsRetry.hidden = true;
    if (document.activeElement === appsHistory) activeAppSortButton().focus({preventScroll:true});
    appsHistory.hidden = true;
    nextAppFocus = focus;
    if (!TV.apps) {
      window.setInstalledApps(request, null, 'Apps are available on Android TV.');
      return;
    }
    TV.apps(sort, request, showHiddenApps);
  }
  window.setInstalledApps = (request, result, error) => {
    if (request !== appsRequest || frame.dataset.screen !== 'apps') return;
    const wasFocused = appsGrid.contains(document.activeElement);
    const retryWasFocused = document.activeElement === appsRetry;
    const focus = nextAppFocus;
    nextAppFocus = '';
    appsGrid.setAttribute('aria-busy', 'false');
    if (!result || error) {
      appLayout = null;
      appFolder = '';
      updateAppsToggle();
      appsGrid.replaceChildren();
      appsStatus.textContent = error || 'Could not load installed apps.';
      appsRetry.textContent = 'Try Again';
      appsRetry.hidden = false;
      if (focus === 'app' && (wasFocused || retryWasFocused || !appsScreen.contains(document.activeElement)))
        appsRetry.focus({preventScroll:true});
      return;
    }
    activeAppSort = appSorts.some(([key]) => key === result.sort) ? result.sort : 'name';
    sortButtons.forEach(button => button.setAttribute('aria-pressed', String(button.dataset.appSort === activeAppSort)));
    appsHistory.hidden = activeAppSort !== 'recent' || result.usageAccess !== false || !TV.appUsageSettings;
    showHiddenApps = result.showHidden === true;
    hiddenAppCount = result.hiddenCount || 0;
    appLayout = {apps: result.apps, folders: result.folders || []};
    for (const folder of appSelections.keys())
      if (folder !== 'all' && folder !== 'hidden' && !appLayout.folders.some(entry => entry.id === folder))
        appSelections.delete(folder);
    if (appFolder && !appLayout.folders.some(folder => folder.id === appFolder)) appFolder = '';
    renderInstalledApps();
    if (focus === 'app' && (wasFocused || retryWasFocused || !appsScreen.contains(document.activeElement))) focusApp();
  };

  function renderInstalledApps() {
    updateAppsToggle();
    if ((appsToggle.hidden && document.activeElement === appsToggle) ||
        (appsFolderBack.hidden && document.activeElement === appsFolderBack))
      activeAppSortButton().focus({preventScroll:true});
    const {apps, folders} = appLayout || {apps: [], folders: []};
    let items;
    if (showHiddenApps) items = apps;
    else if (appFolder) items = apps.filter(app => app.folder === appFolder);
    else {
      const pinned = apps.filter(app => app.pin >= 0).sort((a, b) => a.pin - b.pin);
      const grouped = folders.map(folder => ({
        id: folder.id, label: folder.name, isFolder: true,
        count: apps.filter(app => app.folder === folder.id).length
      }));
      items = [...pinned, ...grouped, ...apps.filter(app => !app.folder && !(app.pin >= 0))];
    }
    appsStatus.textContent = '';
    if (!items.length) appsStatus.textContent = showHiddenApps ? 'No hidden apps.' : appFolder
      ? 'Empty folder. Hold Select on an app to move it here.' : 'No apps are available to open.';
    const selection = appSelection();
    const entries = items.map((app, index) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'classic-app';
      button.dataset.app = app.id;
      button.title = app.label;
      const icon = span('classic-app-icon');
      if (app.isFolder) {
        button.dataset.appFolder = 'true';
        button.setAttribute('aria-label', `${app.label}, folder, ${app.count} apps`);
        icon.append(span('classic-app-folder-icon'));
      } else {
        const image = document.createElement('img');
        image.alt = '';
        image.decoding = 'async';
        image.loading = 'lazy';
        image.onerror = () => {
          image.remove();
          icon.append(span('classic-app-fallback', app.label.charAt(0).toUpperCase()));
        };
        image.src = app.icon;
        icon.append(image);
        if (app.pin >= 0) {
          const marker = span('classic-app-pin');
          marker.setAttribute('aria-hidden', 'true');
          icon.append(marker);
          button.setAttribute('aria-label', `${app.label}, pinned`);
        }
      }
      button.append(icon, span('classic-app-name', app.label));
      button.onfocus = () => {
        selection.id = app.id;
        selection.index = index;
        button.scrollIntoView({block:'nearest',inline:'nearest',behavior:'auto'});
      };
      button.onclick = () => {
        rememberTab(appsTab);
        selection.id = app.id;
        selection.index = index;
        appsStatus.textContent = '';
        if (app.isFolder) openAppFolder(app.id);
        else TV.launchApp?.(app.id);
      };
      return button;
    });
    appsGrid.replaceChildren(...entries);
  }

  window.installedAppFailed = (id, error) => {
    if (frame.dataset.screen === 'apps' && id === appSelection().id) appsStatus.textContent = error;
  };
  window.installedAppVisibilityChanged = () => window.refreshInstalledApps();
  window.refreshInstalledApps = () => {
    if (frame.dataset.screen === 'apps' && !lockedApps) loadApps('', 'app');
  };
  window.lockInstalledApps = () => {
    if (frame.dataset.screen !== 'apps') return;
    lockedApps = true;
    appsRequest++;
    appSelectPress = null;
    appLayout = null;
    appFolder = '';
    appsGrid.replaceChildren();
    appsGrid.setAttribute('aria-busy', 'false');
    appsHistory.hidden = true;
    updateAppsToggle();
    appsStatus.textContent = 'Apps are locked.';
    appsRetry.textContent = 'Unlock Apps';
    appsRetry.hidden = false;
    appsRetry.focus({preventScroll:true});
  };

  function focusAppsTab() {
    nextAppFocus = '';
    tabButtons[appsTab].focus({preventScroll:true});
  }

  function navigateApps(event, focus) {
    if (!event.key.startsWith('Arrow')) return;
    event.preventDefault();
    const direction = event.key;
    if (tabButtons.includes(focus)) {
      if (direction === 'ArrowLeft' || direction === 'ArrowRight') {
        const next = currentTab + (direction === 'ArrowRight' ? 1 : -1);
        if (tabButtons[next]) selectTab(next);
      } else if (direction === 'ArrowDown') focusApp();
      return;
    }
    const controls = [appsFolderBack, ...sortButtons, appsHistory, appsToggle, appsNewFolder].filter(button => !button.hidden);
    const control = controls.indexOf(focus);
    if (control >= 0) {
      if (direction === 'ArrowUp') focusAppsTab();
      else if (direction === 'ArrowDown') focusApp();
      else controls[control + (direction === 'ArrowRight' ? 1 : -1)]?.focus({preventScroll:true});
      return;
    }
    if (focus === appsRetry) {
      if (direction === 'ArrowUp') activeAppSortButton().focus({preventScroll:true});
      return;
    }
    const entries = [...appsGrid.children];
    const index = entries.indexOf(focus);
    if (index < 0) return;
    const column = index % appColumns;
    if (direction === 'ArrowUp') {
      if (index < appColumns) activeAppSortButton().focus({preventScroll:true});
      else entries[index - appColumns].focus({preventScroll:true});
    } else if (direction === 'ArrowDown') {
      if ((Math.floor(index / appColumns) + 1) * appColumns < entries.length)
        entries[Math.min(index + appColumns, entries.length - 1)].focus({preventScroll:true});
    } else if (direction === 'ArrowLeft' && column !== 0) {
      entries[index - 1].focus({preventScroll:true});
    } else if (direction === 'ArrowRight' && column !== appColumns - 1) {
      entries[index + 1]?.focus({preventScroll:true});
    }
  }

  function markTab(index) {
    currentTab = index;
    tabButtons.forEach((tab, i) => tab.setAttribute('aria-pressed', String(i === index)));
  }

  function rememberTab(index) {
    const tabId = tabButtons[index].id;
    if (tabId === rememberedHomeTab) return;
    rememberedHomeTab = tabId;
    TV.rememberHomeTab?.(tabId);
  }

  function selectTab(index) {
    rememberTab(index);
    home(index);
  }

  function home(index, row = 0) {
    search.hidden = true;
    if (window.catalogueMode) window.closeClassicCatalogue();
    markTab(index);
    menuKind = 'home'; currentRow = row;
    if (index !== 0) message('');
    if (index === appsTab) {
      screen('apps', '');
      appsGrid.replaceChildren();
      lockedApps = false;
      showHiddenApps = false;
      appFolder = '';
      appLayout = null;
      updateAppsToggle();
      tabButtons[appsTab].focus({preventScroll:true});
      loadApps('', 'app');
      return;
    }
    screen('menu', titleByTab[index]);
    renderMenu(true);
  }

  window.openLauncherHome = tabId => {
    const index = tabButtons.findIndex(tab => tab.id === tabId);
    home(index < 0 ? appsTab : index);
  };
  window.closeLockedCatalogue = () => home(currentTab);

  function submenu(name, title, row = 0) {
    menuKind = name; currentRow = row;
    message('');
    screen('menu', title);
    renderMenu(true);
  }

  function catalogue(kind, title, query = '') {
    screen('catalogue', title);
    window.openClassicCatalogue(kind, title, query);
  }

  function openGuide(index) {
    category = index;
    screen('guide', categories[index]);
    $('message').style.top = '';
    window.showLiveGuide(c => index === 0 || channelGroup(c) === index);
    markTab(currentTab);
  }

  function activate(index) {
    currentRow = index;
    if (menuKind === 'home') rememberTab(currentTab);
    if (menuKind === 'setup') {
      if (index === 0) submenu('accounts', 'Accounts');
      else if (index === 1) submenu('regions', 'Region');
      else if (index === 2) TV.refresh();
      else TV.classicSetup?.(setupActions[index]);
    } else if (menuKind === 'accounts') {
      TV.classicAccount?.(index);
    } else if (menuKind === 'regions') {
      TV.classicRegion?.(regions[index]);
      submenu('setup', 'System Setup', 1);
    } else if (currentTab === 0) openGuide(index);
    else if (currentTab === 1) {
      if (index === 4) showSearch();
      else catalogue(['continue', 'library', 'movies', 'shows'][index], ['Continue Watching', 'My Library', 'Movies', 'TV Shows'][index]);
    } else if (currentTab === 2) {
      if (index === 0) submenu('setup', 'System Setup');
      else TV.openExtra?.(extraActions[index]);
    } else if (index === 0) openGuide(3);
    else if (index === 1) catalogue('sports-replays', 'Replays by Sport');
    else if (index === 2) catalogue('sports-shows', 'Shows by Sport');
    else catalogue('sports-calendar', 'Sports Calendar');
  }

  const search = document.createElement('form');
  search.id = 'classic-search'; search.hidden = true;
  const label = document.createElement('label'); label.textContent = 'Search movies and TV shows';
  const input = document.createElement('input'); input.type = 'search'; input.id = 'classic-search-input'; label.htmlFor = input.id;
  const filters = document.createElement('div'); filters.className = 'classic-search-filters';
  let searchFilter = 'all';
  [['all','ALL'], ['movie','MOVIES'], ['series','TV SHOWS']].forEach(([key, name]) => {
    const button = document.createElement('button'); button.type = 'button'; button.textContent = name;
    button.setAttribute('aria-pressed', String(key === searchFilter));
    button.onclick = () => {
      searchFilter = key;
      for (const other of filters.children) other.setAttribute('aria-pressed', String(other === button));
      if (input.value.trim()) submitSearch();
    };
    filters.append(button);
  });
  function submitSearch() {
    const q = input.value.trim();
    if (!q) return;
    catalogue('search', 'Search Box Office', q);
    search.hidden = false;
  }
  search.append(label, input, filters);
  search.addEventListener('submit', event => { event.preventDefault(); submitSearch(); });
  frame.append(search);

  function showSearch() {
    screen('catalogue', 'Search Box Office');
    search.hidden = false;
    input.value = '';
    input.focus();
  }

  function showChannelView() {
    const focus = document.activeElement;
    const listRow = rows[Number(focus?.dataset.r)] || rows.find(r => r.index === selected) || rows[0];
    if (!listRow) return;
    guideBefore = focus;
    channelView.replaceChildren();
    for (const p of (listRow.c.schedule || []).filter(p => Date.parse(p.end) > start).slice(0, 8)) {
      const button = document.createElement('button');
      button.textContent = time(Date.parse(p.start)) + '     ' + p.title;
      button.onclick = () => TV.programme?TV.programme(listRow.index,Date.parse(p.start)):watch(listRow.index);
      channelView.append(button);
    }
    if (!channelView.children.length) {
      const button = document.createElement('button'); button.textContent = 'Watch ' + listRow.c.name;
      button.onclick = () => watch(listRow.index); channelView.append(button);
    }
    screen('channel', 'Channel View');
    channelView.firstElementChild.focus();
  }

  function showInfo() {
    const focus = document.activeElement;
    const row = rows[Number(focus?.dataset.r)] || rows[0];
    if (!row) return;
    guideBefore = focus;
    const at = Number(focus.dataset.a) || cursor;
    const programme = G.rows(row.c, start, start + guideSpan()).find(p => p.clipA <= at && at < p.clipB);
    details(row.c, programme);
    screen('info', 'Programme Information');
  }

  function back() {
    search.hidden = true;
    switch (frame.dataset.screen) {
      case 'guide': home(currentTab, currentTab === 0 ? category : currentRow); return true;
      case 'channel':
      case 'info':
        screen('guide', categories[category]);
        if(guideDirty)window.restoreFocus();else guideBefore?.focus({preventScroll:true});
        return true;
      case 'catalogue': home(currentTab, currentRow); return true;
      case 'apps':
        if (appFolder && !lockedApps) { openAppFolder(''); return true; }
        if (showHiddenApps && !lockedApps) { changeAppsView(false); return true; }
        if (document.activeElement === tabButtons[appsTab]) return false;
        focusAppsTab();
        return true;
      default:
        if (menuKind === 'accounts' || menuKind === 'regions') { submenu('setup', 'System Setup', menuKind === 'regions' ? 1 : 0); return true; }
        if (menuKind !== 'home') { home(currentTab); return true; }
        if (menu.contains(document.activeElement)) { tabButtons[currentTab].focus(); return true; }
        return false;
    }
  }

  window.classicShell = {
    get menuVisible() { return frame.dataset.screen === 'menu'; },
    get appsVisible() { return frame.dataset.screen === 'apps'; },
    get modalVisible() { return ['channel','info'].includes(frame.dataset.screen); },
    get searchFilter() { return searchFilter; },
    renderMenu,
    back,
    guide: () => { markTab(0); screen('guide', categories[0]); category = 0; $('message').style.top = ''; },
    tabButton: () => tabButtons[currentTab],
  };
  for (const [index, button] of tabButtons.entries()) {
    drawTab(button, index);
    button.onclick = () => selectTab(index);
  }

  function showAppContext(button) {
    rememberTab(appsTab);
    button.focus({preventScroll:true});
    appsStatus.textContent = '';
    if (button.dataset.appFolder) TV.appFolderContext?.(button.dataset.app);
    else TV.appContext?.(button.dataset.app);
  }

  function hasAppContext(button) {
    return button.dataset.appFolder ? TV.appFolderContext : TV.appContext;
  }

  document.addEventListener('keyup', event => {
    if (!isAppSelect(event) || !appSelectPress) return;
    const {button, started} = appSelectPress;
    appSelectPress = null;
    event.preventDefault();
    if (frame.dataset.screen !== 'apps' || button !== document.activeElement || !appsGrid.contains(button)) return;
    if ((event.timeStamp ?? performance.now()) - started >= appSelectHoldMs) showAppContext(button);
    else button.onclick();
  });

  document.addEventListener('contextmenu', event => {
    const button = event.target?.closest?.('button[data-app]');
    if (!button || frame.dataset.screen !== 'apps' || !appsGrid.contains(button) || !hasAppContext(button)) return;
    event.preventDefault();
    if (!appSelectPress) showAppContext(button);
  });

  document.addEventListener('keydown', event => {
    if (event.target === input || filters.contains(event.target)) return;
    const focus = document.activeElement;
    if (frame.dataset.screen === 'apps') {
      if (focus?.dataset.app && appsGrid.contains(focus) && hasAppContext(focus) && isAppSelect(event)) {
        event.preventDefault();
        if (!event.repeat && !appSelectPress) appSelectPress = {button: focus, started: event.timeStamp ?? performance.now()};
        return;
      }
      navigateApps(event, focus);
      return;
    }
    if (frame.dataset.screen === 'guide') {
      const action = {F2:showChannelView,i:showInfo,Info:showInfo}[event.key];
      if (action) { event.preventDefault(); action(); }
      return;
    }
    if (frame.dataset.screen === 'channel' && ['ArrowDown','ArrowUp'].includes(event.key)) {
      event.preventDefault();
      const index = [...channelView.children].indexOf(focus);
      channelView.children[Math.max(0, Math.min(channelView.children.length - 1, index + (event.key === 'ArrowDown' ? 1 : -1)))]?.focus();
      return;
    }
    if (!window.classicShell.menuVisible || !event.key.startsWith('Arrow')) return;
    event.preventDefault();
    if (['ArrowLeft','ArrowRight'].includes(event.key) && menuKind === 'home') {
      const next = Math.max(0, Math.min(tabButtons.length - 1, currentTab + (event.key === 'ArrowRight' ? 1 : -1)));
      if (next === currentTab) home(currentTab);
      else selectTab(next);
      return;
    }
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      const next = tabButtons.includes(focus) ? currentRow : currentRow + (event.key === 'ArrowDown' ? 1 : -1);
      currentRow = Math.max(0, Math.min(currentOptions().length - 1, next));
      const target=menu.querySelector(`[data-classic-row="${currentRow}"]`);
      if(target)target.focus({preventScroll:true});else renderMenu(true);
    }
  });
  window.addEventListener('resize', queueResize);
  drawRibbons(); resize();
  home(0);
})();
