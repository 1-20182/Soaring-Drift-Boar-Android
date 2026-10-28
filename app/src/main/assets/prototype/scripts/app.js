/* ==========================================================================
   应用层：路由 / 渲染 / 收藏与最近播放联动 / 搜索 / 主题 / 键盘
   仅依赖 data.js（曲库）、library.js（本地数据）、player.js（播放状态机）
   ========================================================================== */
(function () {
  'use strict';

  var SONGS = (window.MF_DATA && window.MF_DATA.songs) || [];
  var byId = Object.create(null);
  SONGS.forEach(function (song) {
    byId[song.id] = song;
  });

  var PLAYLISTS = (window.MF_DATA && window.MF_DATA.playlists) || [];

  var VIEWS = ['recommend', 'favorites', 'recents', 'search'];
  var VIEW_TITLES = {
    recommend: '推荐',
    favorites: '我喜欢',
    recents: '播放历史',
    search: '搜索'
  };

  /* ---------- 基础工具 ---------- */

  function $(sel, root) {
    return (root || document).querySelector(sel);
  }

  function $$(sel, root) {
    return Array.prototype.slice.call((root || document).querySelectorAll(sel));
  }

  function setText(el, value) {
    if (el && el.textContent !== value) el.textContent = value;
  }

  function esc(str) {
    return String(str).replace(/[&<>"]/g, function (ch) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[ch];
    });
  }

  function fmt(sec) {
    var total = Math.max(0, Math.round(Number(sec) || 0));
    var m = Math.floor(total / 60);
    var s = total % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }

  function icon(id) {
    return '<svg class="icon" aria-hidden="true"><use href="#' + id + '"/></svg>';
  }

  function rgbOf(hex) {
    var h = String(hex).replace('#', '');
    if (h.length === 3) h = h[0] + h[0] + h[1] + h[1] + h[2] + h[2];
    var n = parseInt(h, 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }

  function tint(hex, alpha) {
    var c = rgbOf(hex);
    return 'rgba(' + c[0] + ',' + c[1] + ',' + c[2] + ',' + alpha + ')';
  }

  /* 把封面色按 amount 推向白，再挂一个透明度：舞台光只用「封面的颜色」，
     不引入封面色系之外的任何色相。 */
  function towardWhite(hex, amount, alpha) {
    var c = rgbOf(hex);
    var out = c.map(function (v) {
      return Math.round(v + (255 - v) * amount);
    });
    return 'rgba(' + out[0] + ',' + out[1] + ',' + out[2] + ',' + alpha + ')';
  }

  function coverHTML(song, sizeClass) {
    return (
      '<span class="cover ' + sizeClass + ' m-' + song.motif + '" aria-hidden="true" ' +
      'style="--c1:' + song.c[0] + ';--c2:' + song.c[1] + ';--c3:' + song.c[2] + '">' +
      '<span class="motif"></span></span>'
    );
  }

  function paintCover(el, song) {
    if (!el || !song) return;
    el.style.setProperty('--c1', song.c[0]);
    el.style.setProperty('--c2', song.c[1]);
    el.style.setProperty('--c3', song.c[2]);
    el.classList.remove('m-ring', 'm-sun', 'm-line');
    el.classList.add('m-' + song.motif);
  }

  /* ---------- DOM 引用 ---------- */

  var els = {
    topbar: $('.topbar'),
    topbarTitle: $('.topbar-title'),
    railToggle: $('#railToggle'),
    railScrim: $('#railScrim'),
    identifyBtn: $('#identifyBtn'),
    views: {
      recommend: $('#view-recommend'),
      favorites: $('#view-favorites'),
      recents: $('#view-recents'),
      search: $('#view-search')
    },

    todayLabel: $('#todayLabel'),
    playlistQuick: $('#playlistQuick'),
    favQuickCount: $('#favQuickCount'),
    recentQuickCount: $('#recentQuickCount'),

    vinylSection: $('#vinylSection'),
    vinylDisc: $('#vinylDisc'),
    vinylLabel: $('#vinylLabel'),
    vinylPicker: $('#vinylPicker'),
    vinylMeta: $('#vinylMeta'),
    plTitle: $('#plTitle'),
    plDesc: $('#plDesc'),
    plMeta: $('#plMeta'),
    plTracks: $('#plTracks'),
    plPlayAll: $('#plPlayAll'),

    recommendCount: $('#recommendCount'),
    playAllRecommend: $('#playAllRecommend'),
    recommendBody: $('#recommendBody'),

    favCount: $('#favCount'),
    favoritesBody: $('#favoritesBody'),

    recentsCount: $('#recentsCount'),
    recentsBody: $('#recentsBody'),
    recentsClear: $('#recentsClear'),

    dock: $('#dock'),
    dockMain: $('#dockMain'),
    dockCover: $('#dockCover'),
    dockTitle: $('#dockTitle'),
    dockArtist: $('#dockArtist'),
    dockPrev: $('#dockPrev'),
    dockPlay: $('#dockPlay'),
    dockNext: $('#dockNext'),
    dockProgress: $('#dockProgress'),

    player: $('#player'),
    playerScrim: $('#playerScrim'),
    playerCard: $('#playerCard'),
    playerBloom: $('#playerBloom'),
    playerClose: $('#playerClose'),
    playerQueueToggle: $('#playerQueueToggle'),
    playerQueue: $('#playerQueue'),
    queueMeta: $('#queueMeta'),
    queueList: $('#queueList'),
    playerCover: $('#playerCover'),
    playerTitle: $('#playerTitle'),
    playerSub: $('#playerSub'),
    playerRange: $('#playerRange'),
    timeCurrent: $('#timeCurrent'),
    timeTotal: $('#timeTotal'),
    playerPrev: $('#playerPrev'),
    playerPlay: $('#playerPlay'),
    playerNext: $('#playerNext'),
    playerFav: $('#playerFav'),
    playerOpenSearch: $('#playerOpenSearch'),

    searchInput: $('#searchInput'),
    searchClear: $('#searchClear'),
    searchResults: $('#searchResults'),

    themeToggleDesktop: $('#themeToggleDesktop'),
    themeLabelDesktop: $('#themeLabelDesktop'),

    toast: $('#toast')
  };

  /* ---------- 页面状态 ---------- */

  var currentView = 'recommend';
  var demoState = 'ready';
  var searchQueue = [];
  var seeking = false;
  var clearArmed = false;
  var clearTimer = null;
  var toastTimer = null;
  var coverAnim = null;
  var identifyTimer = null;
  var playerDragTimer = null;
  var railMedia = window.matchMedia ? window.matchMedia('(max-width: 999px)') : null;

  var currentPlaylistId = PLAYLISTS.length ? PLAYLISTS[0].id : null;
  var currentPlaylistIds = PLAYLISTS.length ? PLAYLISTS[0].tracks.slice() : [];

  /* 推荐歌单卡片里最多预览几首（超过只显示「还有 N 首」） */
  var PREVIEW_TRACKS = 3;

  /* ---------- 列表渲染 ---------- */

  function rowHTML(song, index) {
    var fav = window.MFLibrary.isFav(song.id);
    return (
      '<li class="row" data-id="' + song.id + '">' +
        '<button class="row-main" type="button" data-play="' + song.id + '" ' +
          'aria-label="播放 ' + esc(song.title) + '">' +
          '<span class="row-idx"><span class="idx-num">' + (index + 1) + '</span>' +
            '<span class="eq" aria-hidden="true"><i></i><i></i><i></i></span></span>' +
          coverHTML(song, 'cover-xs') +
          '<span class="row-text">' +
            '<span class="row-title">' + esc(song.title) + '</span>' +
            '<span class="row-sub">' + esc(song.artist) + ' · ' + esc(song.album) + '</span>' +
          '</span>' +
        '</button>' +
        '<button class="icon-btn fav-btn' + (fav ? ' is-fav' : '') + '" type="button" ' +
          'data-fav="' + song.id + '" aria-pressed="' + (fav ? 'true' : 'false') + '" ' +
          'aria-label="' + (fav ? '取消收藏 ' : '收藏 ') + esc(song.title) + '">' +
          icon('i-heart') +
        '</button>' +
        '<span class="row-dur">' + fmt(song.duration) + '</span>' +
      '</li>'
    );
  }

  function listHTML(list) {
    var out = '<ul class="list">';
    for (var i = 0; i < list.length; i++) out += rowHTML(list[i], i);
    return out + '</ul>';
  }

  /* 今日推荐 = 一张「算法生成的专辑」卡：不再平铺曲目列表。
     全部推荐曲同属一张专辑时直接用该专辑名，否则显示「每日推荐」。 */
  function albumCardHTML(list) {
    if (!list || !list.length) return '';
    var first = list[0];
    var sameAlbum = list.every(function (s) { return s.album === first.album; });
    var title = sameAlbum && first.album ? first.album : '每日推荐';
    var seconds = list.reduce(function (acc, s) { return acc + (s.duration || 0); }, 0);
    var mins = Math.max(1, Math.round(seconds / 60));
    return (
      '<div class="album-card">' +
        '<div class="album-cover-slot">' + coverHTML(first, 'cover-md') + '</div>' +
        '<div class="album-info">' +
          '<span class="album-eyebrow">为你挑选</span>' +
          '<span class="album-title">' + esc(title) + '</span>' +
          '<span class="album-meta">' + list.length + ' 首 · 约 ' + mins + ' 分钟</span>' +
        '</div>' +
        '<button class="pill is-primary album-play" type="button" data-play-album="1">' +
          icon('i-play') + '播放全部' +
        '</button>' +
      '</div>'
    );
  }

  function skeletonHTML(count) {
    var out = '<ul class="list" aria-hidden="true">';
    for (var i = 0; i < count; i++) {
      out +=
        '<li class="skeleton">' +
          '<span class="skeleton-cover"></span>' +
          '<span class="skeleton-lines">' +
            '<span class="skeleton-line"></span>' +
            '<span class="skeleton-line"></span>' +
          '</span>' +
        '</li>';
    }
    return out + '</ul>';
  }

  function emptyHTML(opts) {
    var actions = (opts.actions || [])
      .map(function (action) {
        return '<button class="pill" type="button" ' + (action.attrs || '') + '>' + esc(action.label) + '</button>';
      })
      .join('');
    return (
      '<div class="empty">' +
        icon(opts.icon) +
        '<p class="empty-title">' + esc(opts.title) + '</p>' +
        '<p class="empty-text">' + esc(opts.text) + '</p>' +
        (actions ? '<div class="empty-actions">' + actions + '</div>' : '') +
      '</div>'
    );
  }

  function totalMinutes() {
    var sum = SONGS.reduce(function (acc, song) {
      return acc + song.duration;
    }, 0);
    return Math.round(sum / 60);
  }

  /* ---------- 首页入口与推荐歌单 ---------- */

  function renderHomeEntries() {
    setText(els.playlistQuick, PLAYLISTS.length + ' 张');
    setText(els.favQuickCount, window.MFLibrary.getFavorites().length + ' 首');
    setText(els.recentQuickCount, window.MFLibrary.getRecents().length + ' 首');
  }

  function playlistById(id) {
    for (var i = 0; i < PLAYLISTS.length; i++) {
      if (PLAYLISTS[i].id === id) return PLAYLISTS[i];
    }
    return null;
  }

  function renderVinyls() {
    els.vinylPicker.innerHTML = PLAYLISTS.map(function (pl) {
      return (
        '<button class="chip" type="button" role="tab" data-playlist="' + pl.id + '" ' +
          'aria-pressed="' + (pl.id === currentPlaylistId ? 'true' : 'false') + '">' +
          esc(pl.name) +
        '</button>'
      );
    }).join('');
  }

  function selectPlaylist(id) {
    var pl = playlistById(id);
    if (!pl) return;

    currentPlaylistId = pl.id;
    currentPlaylistIds = pl.tracks.filter(function (songId) {
      return !!byId[songId];
    });

    $$('[data-playlist]', els.vinylPicker).forEach(function (chip) {
      chip.setAttribute('aria-pressed', chip.getAttribute('data-playlist') === id ? 'true' : 'false');
    });

    /* 盘心沿用歌单自身配色：浅 → 中 → 深，与径向高光方向一致 */
    els.vinylLabel.style.setProperty('--v1', pl.c[2]);
    els.vinylLabel.style.setProperty('--v2', pl.c[1]);
    els.vinylLabel.style.setProperty('--v3', pl.c[0]);

    var songs = currentPlaylistIds.map(function (songId) {
      return byId[songId];
    });
    var seconds = songs.reduce(function (acc, song) {
      return acc + song.duration;
    }, 0);

    setText(els.plTitle, pl.name);
    setText(els.plDesc, pl.desc);
    setText(els.plMeta, songs.length + ' 首 · 约 ' + Math.max(1, Math.round(seconds / 60)) + ' 分钟');
    setText(els.vinylMeta, PLAYLISTS.length + ' 张');

    /* 预览只留前 3 首：卡片高度不再随歌单长度增长（真实歌单动辄上百首，
       全量铺开会把整屏吃掉）。第 4 首起用一行「还有 N 首」兜住信息。 */
    var previewSongs = songs.slice(0, PREVIEW_TRACKS);
    var restCount = Math.max(0, songs.length - previewSongs.length);
    els.plTracks.innerHTML = previewSongs
      .map(function (song, i) {
        return (
          '<li>' +
            '<button class="pl-track" type="button" data-play="' + song.id + '" ' +
              'aria-label="播放 ' + esc(song.title) + '">' +
              '<span class="pl-track-index">' + (i + 1) + '</span>' +
              '<span class="pl-track-title">' + esc(song.title) + ' · ' + esc(song.artist) + '</span>' +
              '<span class="pl-track-dur">' + fmt(song.duration) + '</span>' +
            '</button>' +
          '</li>'
        );
      })
      .join('') +
      (restCount > 0
        ? '<li><span class="pl-more">还有 ' + restCount + ' 首</span></li>'
        : '');

    syncPlayingRows();
  }

  /* 唱片只在真正播放时旋转，暂停即停住 */
  function syncVinylSpin(st) {
    if (els.vinylDisc) els.vinylDisc.setAttribute('data-spinning', st.playing ? 'true' : 'false');
  }

  /* ---------- 三个列表页 ---------- */

  function renderRecommend() {
    var body = els.recommendBody;
    body.setAttribute('aria-busy', demoState === 'loading' ? 'true' : 'false');
    els.playAllRecommend.disabled = demoState !== 'ready';

    if (demoState === 'ready') {
      setText(els.recommendCount, '');
      body.innerHTML = albumCardHTML(SONGS);
    } else if (demoState === 'loading') {
      setText(els.recommendCount, '正在准备…');
      body.innerHTML = skeletonHTML(5);
    } else if (demoState === 'error') {
      setText(els.recommendCount, '加载失败');
      body.innerHTML = emptyHTML({
        icon: 'i-alert',
        title: '推荐加载失败',
        text: '网络或服务暂时不可用。重试通常即可恢复，不影响收藏与本地播放。',
        actions: [{ label: '重新加载', attrs: 'data-demo-retry="1"' }]
      });
    } else {
      setText(els.recommendCount, '暂无推荐');
      body.innerHTML = emptyHTML({
        icon: 'i-note',
        title: '今天没有推荐',
        text: '推荐只是锦上添花。先放一首收藏里的歌，或从曲库里随便挑一首。',
        actions: [{ label: '随便放一首', attrs: 'data-play-first="1"' }]
      });
    }
    syncPlayingRows();
  }

  function renderFavorites() {
    var list = window.MFLibrary.getFavorites();
    setText(els.favCount, String(list.length));
    if (!list.length) {
      els.favoritesBody.innerHTML = emptyHTML({
        icon: 'i-heart',
        title: '还没有收藏',
        text: '在任意列表点右侧的心形按钮，收藏会立刻出现在这里，并保存在本机。',
        actions: [{ label: '去推荐页看看', attrs: 'data-goto="recommend"' }]
      });
    } else {
      els.favoritesBody.innerHTML = listHTML(list);
    }
    syncPlayingRows();
  }

  function resetClear() {
    clearArmed = false;
    window.clearTimeout(clearTimer);
    clearTimer = null;
    els.recentsClear.classList.remove('is-confirm');
    setText(els.recentsClear, '清空');
  }

  function renderRecents() {
    var list = window.MFLibrary.getRecents();
    setText(els.recentsCount, String(list.length));
    els.recentsClear.disabled = !list.length;
    if (!list.length) {
      els.recentsBody.innerHTML = emptyHTML({
        icon: 'i-clock',
        title: '还没有播放记录',
        text: '播放任意一首歌，这里会按最近顺序记录；同一首只保留最新一条，最多 50 首。',
        actions: [{ label: '去推荐页', attrs: 'data-goto="recommend"' }]
      });
    } else {
      els.recentsBody.innerHTML = listHTML(list);
    }
    resetClear();
    syncPlayingRows();
  }

  /* ---------- 播放状态渲染 ---------- */

  function syncPlayingRows() {
    var st = window.MFPlayer.getState();
    var currentId = st.song ? st.song.id : null;
    $$('.row[data-id]').forEach(function (row) {
      var on = row.getAttribute('data-id') === currentId;
      row.classList.toggle('is-playing', on);
      row.classList.toggle('is-paused', on && !st.playing);
    });
    $$('.pl-track[data-play]').forEach(function (btn) {
      btn.classList.toggle('is-playing', btn.getAttribute('data-play') === currentId);
    });
    syncVinylSpin(st);
  }

  function syncFavButtons() {
    $$('[data-fav]').forEach(function (btn) {
      var id = btn.getAttribute('data-fav');
      var on = window.MFLibrary.isFav(id);
      btn.classList.toggle('is-fav', on);
      btn.setAttribute('aria-pressed', on ? 'true' : 'false');
      btn.setAttribute('aria-label', (on ? '取消收藏 ' : '收藏 ') + ((byId[id] && byId[id].title) || ''));
    });

    var st = window.MFPlayer.getState();
    var fav = st.song ? window.MFLibrary.isFav(st.song.id) : false;
    els.playerFav.classList.toggle('is-fav', fav);
    els.playerFav.setAttribute('aria-pressed', fav ? 'true' : 'false');
    els.playerFav.setAttribute('aria-label', fav ? '取消收藏当前歌曲' : '收藏当前歌曲');
  }

  function paintProgress(st) {
    var duration = st.duration || 0;
    var ratio = duration > 0 ? Math.max(0, Math.min(1, st.position / duration)) : 0;

    setText(els.timeCurrent, fmt(st.position));
    setText(els.timeTotal, fmt(duration));
    els.dockProgress.style.width = (ratio * 100).toFixed(2) + '%';

    if (!seeking) {
      els.playerRange.value = String(Math.round(ratio * 1000));
      els.playerRange.style.setProperty('--p', (ratio * 100).toFixed(2) + '%');
    }
  }

  function paintTransport(st) {
    var song = st.song;

    els.dock.setAttribute('data-empty', song ? 'false' : 'true');
    setText(els.dockTitle, song ? song.title : '还没有播放');
    setText(els.dockArtist, song ? song.artist : '选择一首歌开始');
    if (song) paintCover(els.dockCover, song);

    els.dockPrev.disabled = !song;
    els.dockNext.disabled = !song;
    els.dockPlay.disabled = !song;
    els.dockPlay.innerHTML = icon(st.playing ? 'i-pause' : 'i-play');
    els.dockPlay.setAttribute('aria-label', st.playing ? '暂停' : '播放');

    els.playerPrev.disabled = !song;
    els.playerNext.disabled = !song;
    els.playerPlay.disabled = !song;
    els.playerPlay.setAttribute('aria-label', st.playing ? '暂停' : '播放');
    els.playerRange.disabled = !song;

    var icons = els.playerPlay.querySelectorAll('.transport-icon .icon');
    if (icons.length === 2) {
      icons[0].setAttribute('data-state', st.playing ? 'off' : 'on');
      icons[1].setAttribute('data-state', st.playing ? 'on' : 'off');
    }

    setText(els.playerTitle, song ? song.title : '—');
    setText(els.playerSub, song ? song.artist + ' · ' + song.album : '—');
    if (song) paintCover(els.playerCover, song);

    paintProgress(st);
    syncFavButtons();
    updateDocTitle(st);
  }

  function updateDocTitle(st) {
    document.title = st.song ? st.song.title + ' · 悠音流' : '悠音流 · 极简玻璃原型';
  }

  function renderQueue(st) {
    setText(els.queueMeta, st.queue.length ? st.index + 1 + ' / ' + st.queue.length : '');
    var out = '';
    st.queue.forEach(function (song, i) {
      var on = i === st.index;
      out +=
        '<li class="row' + (on ? ' is-playing' : '') + (on && !st.playing ? ' is-paused' : '') + '" data-id="' + song.id + '">' +
          '<button class="row-main" type="button" data-queue-index="' + i + '" ' +
            'aria-label="播放 ' + esc(song.title) + '">' +
            coverHTML(song, 'cover-xs') +
            '<span class="row-text">' +
              '<span class="row-title">' + esc(song.title) + '</span>' +
              '<span class="row-sub">' + esc(song.artist) + '</span>' +
            '</span>' +
          '</button>' +
          '<span class="row-dur">' + fmt(song.duration) + '</span>' +
        '</li>';
    });
    els.queueList.innerHTML = out;
  }

  function pulseCover() {
    var el = els.playerCover;
    if (!el || typeof el.animate !== 'function') return;
    if (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    if (coverAnim) {
      try {
        coverAnim.cancel();
      } catch (e) {
        /* 被新一次切歌取消属预期 */
      }
    }
    coverAnim = el.animate(
      [
        { opacity: 0, transform: 'scale(0.975)' },
        { opacity: 1, transform: 'scale(1)' }
      ],
      { duration: 260, easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)' }
    );
  }

  function paintPlayerAmbience(song) {
    if (!song) return;
    var dark = currentTheme() === 'dark';

    /* 播放页的舞台光全部来自封面：顶部一束、底部一片、卡后面一团。
       页面基底仍是黑白灰，彩色只作为封面投下的光出现 —— 这也正是玻璃卡
       唯一能折射到的东西：一团有颜色、有硬边的光。 */
    els.player.style.setProperty(
      '--pc-1',
      towardWhite(song.c[1], dark ? 0.3 : 0.58, dark ? 0.1 : 0.32)
    );
    els.player.style.setProperty('--pc-2', tint(song.c[0], dark ? 0.86 : 0.5));

    /* 播放页玻璃卡的折射源：跟着封面走的一团彩色明暗。 */
    if (els.playerBloom) {
      els.playerBloom.style.setProperty(
        '--pb-hi',
        towardWhite(song.c[2], dark ? 0.32 : 0.52, 0.6)
      );
      els.playerBloom.style.setProperty('--pb-lo', tint(song.c[0], 0.72));
    }
  }

  /* ---------- 路由 ---------- */

  /* 侧栏两种形态：桌面折叠（rail-off）/ 窄屏抽屉（rail-open） */
  function railIsDrawer() {
    return !!railMedia && railMedia.matches;
  }

  function setRail(open) {
    if (railIsDrawer()) {
      document.body.classList.remove('rail-off');
      document.body.classList.toggle('rail-open', open);
    } else {
      document.body.classList.remove('rail-open');
      document.body.classList.toggle('rail-off', !open);
    }
    els.railToggle.setAttribute('aria-expanded', open ? 'true' : 'false');
  }

  function toggleRail() {
    var drawer = railIsDrawer();
    var open = drawer
      ? document.body.classList.contains('rail-open')
      : !document.body.classList.contains('rail-off');
    setRail(!open);
  }

  function showView(name) {
    if (VIEWS.indexOf(name) === -1) name = 'recommend';
    var changed = name !== currentView;
    currentView = name;

    VIEWS.forEach(function (view) {
      els.views[view].hidden = view !== name;
    });

    $$('[data-nav]').forEach(function (link) {
      if (link.getAttribute('data-nav') === name) link.setAttribute('aria-current', 'page');
      else link.removeAttribute('aria-current');
    });

    setText(els.topbarTitle, VIEW_TITLES[name]);
    /* 听歌识曲只出现在首页 */
    if (els.topbar) els.topbar.setAttribute('data-identify', name === 'recommend' ? 'on' : 'off');

    /* 窄屏抽屉：切页即收起 */
    if (railIsDrawer() && document.body.classList.contains('rail-open')) setRail(false);

    if (name === 'search') {
      renderSearch(els.searchInput.value);
      window.setTimeout(function () {
        if (currentView === 'search') els.searchInput.focus({ preventScroll: true });
      }, 60);
    }

    if (changed) window.scrollTo(0, 0);
  }

  function setPlayerOpen(open) {
    if (open === !els.player.hidden) return;
    els.player.hidden = !open;
    document.body.classList.toggle('has-player', open);
    resetPlayerDrag();
    if (open) {
      var st = window.MFPlayer.getState();
      paintTransport(st);
      renderQueue(st);
      pulseCover();
      /* 遮罩淡入交给 class + transition：下一帧再加，浏览器才有起始值可补间
         （不能用 .player 的 keyframes —— 会把容器提成 backdrop root，玻璃全废） */
      els.player.classList.remove('is-open');
      void els.player.offsetWidth; /* 强制先落一帧 opacity:0，补间才有起点 */
      window.requestAnimationFrame(function () {
        els.player.classList.add('is-open');
      });
      if (els.playerClose.focus) els.playerClose.focus({ preventScroll: true });
    } else {
      els.player.classList.remove('is-open');
      if (document.activeElement === els.playerClose) document.activeElement.blur();
    }
  }

  /* ---------- 播放卡片：边缘/握把手势 ----------
     卡片是一张实体：手指从边缘或握把抓起时跟手位移，按水平位移微微旋转，
     距离越远缩得越扁一点；松手按位移和速度决定「回弹」还是「甩出去」。
     位移全部写进 --drag-*，transform 只在 CSS 里定义一次，动画不抢它。 */

  function resetPlayerDrag() {
    window.clearTimeout(playerDragTimer);
    playerDragTimer = null;
    var card = els.playerCard;
    if (card) {
      card.classList.remove('is-dragging', 'is-leaving');
      card.style.removeProperty('--drag-x');
      card.style.removeProperty('--drag-y');
      card.style.removeProperty('--drag-r');
      card.style.removeProperty('--drag-s');
    }
    if (els.playerScrim) {
      els.playerScrim.style.transition = '';
      els.playerScrim.style.opacity = '';
    }
  }

  function initPlayerDrag() {
    var card = els.playerCard;
    var scrim = els.playerScrim;
    if (!card || !scrim) return;

    var dragging = false;
    var pointerId = null;
    var origin = null;
    var lastX = 0;
    var lastY = 0;
    var lastT = 0;
    var vx = 0;
    var vy = 0;

    /* 能打断拖拽的东西：按钮、链接、输入框、队列列表（要能自己滚） */
    function isInteractive(target) {
      return !!(target && target.closest &&
        target.closest('button, a, input, select, textarea, [role="button"], .queue-list'));
    }

    /* 边缘带：卡片四边 min(26px, 宽 6%) 以内算「摸到边」 */
    function hitEdge(e) {
      var rect = card.getBoundingClientRect();
      var band = Math.min(26, rect.width * 0.06);
      var x = e.clientX - rect.left;
      var y = e.clientY - rect.top;
      return x <= band || y <= band || x >= rect.width - band || y >= rect.height - band;
    }

    function grab(e) {
      if (els.player.hidden || card.classList.contains('is-leaving')) return;
      if (e.pointerType === 'mouse' && e.button !== 0) return;

      var interactive = isInteractive(e.target);
      var fromHandle = !interactive && !!e.target.closest('.player-grip, .player-top');
      if (!fromHandle) {
        if (interactive) return;
        if (!hitEdge(e)) return;
      }

      dragging = true;
      pointerId = e.pointerId;
      origin = { x: e.clientX, y: e.clientY };
      lastX = e.clientX;
      lastY = e.clientY;
      lastT = e.timeStamp;
      vx = 0;
      vy = 0;

      card.classList.remove('is-leaving');
      card.classList.add('is-dragging');
      /* 拖拽过程中遮罩要立刻跟手，不能等 240ms 过渡 */
      scrim.style.transition = 'none';
      try {
        card.setPointerCapture(e.pointerId);
      } catch (err) {
        /* Safari 旧版可能不支持，忽略即可 */
      }
    }

    function move(e) {
      if (!dragging || e.pointerId !== pointerId) return;

      var dx = e.clientX - origin.x;
      var dy = e.clientY - origin.y;
      /* 向上拉阻尼更重：像把卡片从桌面上抬起来，而不是甩飞 */
      var dyVis = dy < 0 ? dy * 0.62 : dy;
      var dist = Math.sqrt(dx * dx + dyVis * dyVis);

      var dt = Math.max(8, e.timeStamp - lastT);
      vx = (e.clientX - lastX) / dt;
      vy = (e.clientY - lastY) / dt;
      lastX = e.clientX;
      lastY = e.clientY;
      lastT = e.timeStamp;

      card.style.setProperty('--drag-x', dx.toFixed(1) + 'px');
      card.style.setProperty('--drag-y', dyVis.toFixed(1) + 'px');
      card.style.setProperty('--drag-r', Math.max(-6, Math.min(6, dx * 0.035)).toFixed(2) + 'deg');
      card.style.setProperty('--drag-s', Math.max(0.94, 1 - dist * 0.00035).toFixed(3));

      scrim.style.opacity = Math.max(0.18, 1 - dist / 520).toFixed(3);
    }

    /* 松手：先把 is-dragging 摘掉让 transition 接手，下一帧再清变量，
       这样浏览器能拿到「拖拽态」的起始值，回弹才是连续的。 */
    function settle() {
      dragging = false;
      pointerId = null;
      card.classList.remove('is-dragging');
      window.requestAnimationFrame(function () {
        card.style.removeProperty('--drag-x');
        card.style.removeProperty('--drag-y');
        card.style.removeProperty('--drag-r');
        card.style.removeProperty('--drag-s');
        scrim.style.transition = '';
        scrim.style.opacity = '';
      });
    }

    function flyOut(dx, dy) {
      dragging = false;
      pointerId = null;
      card.classList.remove('is-dragging');
      card.classList.add('is-leaving');

      var rect = card.getBoundingClientRect();
      var horizontal = Math.abs(vx) > Math.abs(vy);
      var outX = dx;
      var outY = dy;
      var spin = 0;

      if (horizontal) {
        outX = dx + (vx >= 0 ? 1 : -1) * (window.innerWidth + rect.width);
        outY = dy + vy * 160;
        spin = vx >= 0 ? 9 : -9;
      } else {
        outX = dx + vx * 160;
        outY = dy + (vy >= 0 ? 1 : -1) * (window.innerHeight + rect.height);
        spin = Math.max(-9, Math.min(9, dx * 0.05));
      }

      card.style.setProperty('--drag-x', outX.toFixed(0) + 'px');
      card.style.setProperty('--drag-y', outY.toFixed(0) + 'px');
      card.style.setProperty('--drag-r', spin.toFixed(2) + 'deg');
      card.style.setProperty('--drag-s', '0.94');
      scrim.style.transition = '';
      scrim.style.opacity = '0';

      window.clearTimeout(playerDragTimer);
      playerDragTimer = window.setTimeout(closePlayer, 240);
    }

    function release(e) {
      if (!dragging || e.pointerId !== pointerId) return;
      try {
        card.releasePointerCapture(pointerId);
      } catch (err) {
        /* 已经释放过就忽略 */
      }
      var dx = e.clientX - origin.x;
      var dy = e.clientY - origin.y;
      var flung = Math.abs(dy) > 120 || Math.abs(dx) > 160 ||
        Math.abs(vy) > 0.9 || Math.abs(vx) > 1.2;
      if (flung) flyOut(dx, dy < 0 ? dy * 0.62 : dy);
      else settle();
    }

    function cancel(e) {
      if (!dragging || e.pointerId !== pointerId) return;
      settle();
    }

    card.addEventListener('pointerdown', grab);
    card.addEventListener('pointermove', move);
    card.addEventListener('pointerup', release);
    card.addEventListener('pointercancel', cancel);
  }

  function openPlayer() {
    if (!window.MFPlayer.getState().hasTrack) {
      toast('先从列表里选一首歌');
      return;
    }
    if (location.hash !== '#/player') location.hash = '#/player';
  }

  function closePlayer() {
    if (location.hash === '#/player') location.hash = '#/' + currentView;
    else setPlayerOpen(false);
  }

  function route() {
    var raw = (location.hash || '').replace(/^#\/?/, '');
    var name = raw.split('/')[0] || 'recommend';

    if (name === 'player') {
      if (!window.MFPlayer.getState().hasTrack) {
        location.replace('#/' + currentView);
        return;
      }
      showView(currentView);
      setPlayerOpen(true);
      return;
    }

    if (VIEWS.indexOf(name) === -1) name = 'recommend';
    setPlayerOpen(false);
    showView(name);
  }

  /* ---------- 搜索 ---------- */

  function renderSearch(query) {
    var q = (query || '').trim().toLowerCase();
    updateSearchClear();
    var list = SONGS.filter(function (song) {
      if (!q) return true;
      return (song.title + ' ' + song.artist + ' ' + song.album).toLowerCase().indexOf(q) !== -1;
    });
    searchQueue = list.map(function (song) {
      return song.id;
    });

    if (!list.length) {
      els.searchResults.innerHTML =
        '<p class="search-hint">没有找到与“' + esc(query.trim()) + '”相关的歌曲，换一个关键词试试。</p>';
      return;
    }

    els.searchResults.innerHTML =
      '<p class="search-hint">' +
        (q ? '找到 ' + list.length + ' 首' : '全部 ' + list.length + ' 首 · 输入关键词筛选') +
      '</p>' +
      listHTML(list);
    syncPlayingRows();
  }

  function updateSearchClear() {
    els.searchClear.hidden = !els.searchInput.value;
  }

  /* 搜索是页内视图：进入即路由到 #/search，而不是叠一层浮层 */
  function openSearch() {
    if (location.hash === '#/search') {
      els.searchInput.focus({ preventScroll: true });
      return;
    }
    location.hash = '#/search';
  }

  /* ---------- 提示 ---------- */

  function toast(message) {
    els.toast.textContent = message;
    els.toast.classList.add('is-visible');
    window.clearTimeout(toastTimer);
    toastTimer = window.setTimeout(function () {
      els.toast.classList.remove('is-visible');
    }, 1800);
  }

  /* ---------- 主题 ---------- */

  function currentTheme() {
    return document.documentElement.getAttribute('data-theme') === 'dark' ? 'dark' : 'light';
  }

  function applyTheme(theme, persist) {
    document.documentElement.setAttribute('data-theme', theme);
    if (persist !== false) {
      try {
        localStorage.setItem('mf.min.theme', theme);
      } catch (e) {
        /* 忽略存储失败 */
      }
    }

    var meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', theme === 'dark' ? '#070708' : '#f2f2f3');

    $$('#themeToggleDesktop use').forEach(function (use) {
      use.setAttribute('href', theme === 'dark' ? '#i-sun' : '#i-moon');
    });

    setText(els.themeLabelDesktop, theme === 'dark' ? '浅色外观' : '深色外观');
    els.themeToggleDesktop.setAttribute(
      'aria-label',
      theme === 'dark' ? '切换到浅色外观' : '切换到深色外观'
    );

    /* 播放页的舞台光取自封面，深浅主题的取色不同，切换后必须重刷 */
    if (window.MFPlayer) {
      var st = window.MFPlayer.getState();
      if (st && st.song) paintPlayerAmbience(st.song);
    }
  }

  function toggleTheme() {
    applyTheme(currentTheme() === 'dark' ? 'light' : 'dark');
  }

  /* ---------- 交互动作 ---------- */

  function playScopeFor(btn) {
    if (btn.closest('#searchResults')) return searchQueue;
    if (btn.closest('#plTracks')) return currentPlaylistIds;
    if (btn.closest('#view-favorites')) return window.MFLibrary.getFavoriteIds();
    if (btn.closest('#view-recents')) return window.MFLibrary.getRecentIds();
    return SONGS.map(function (song) {
      return song.id;
    });
  }

  function onPlayClick(btn) {
    var id = btn.getAttribute('data-play');
    if (!byId[id]) return;
    window.MFPlayer.playSong(id, playScopeFor(btn));
  }

  function onFavClick(btn) {
    var id = btn.getAttribute('data-fav');
    var song = byId[id];
    if (!song) return;

    var added = window.MFLibrary.toggleFav(id);
    syncFavButtons();

    btn.classList.remove('is-popping');
    void btn.offsetWidth;
    btn.classList.add('is-popping');

    toast(added ? '已收藏《' + song.title + '》' : '已取消收藏');
  }

  function setDemo(state) {
    demoState = state;
    $$('[data-demo]').forEach(function (chip) {
      chip.setAttribute('aria-pressed', chip.getAttribute('data-demo') === state ? 'true' : 'false');
    });
    renderRecommend();
  }

  /* ---------- 事件绑定 ---------- */

  /* 指针跟随高光：只有精确指针设备才启用，rAF 节流，避免滚动/移动端额外开销 */
  function initGlassPointer() {
    if (!window.matchMedia || !window.matchMedia('(hover: hover) and (pointer: fine)').matches) return;
    if (typeof window.requestAnimationFrame !== 'function') return;

    var raf = 0;
    var pending = null;

    document.addEventListener('pointermove', function (e) {
      var el = e.target && e.target.closest ? e.target.closest('.glass') : null;
      if (!el) return;
      pending = { el: el, x: e.clientX, y: e.clientY };
      if (raf) return;
      raf = window.requestAnimationFrame(function () {
        raf = 0;
        var p = pending;
        pending = null;
        if (!p) return;
        var r = p.el.getBoundingClientRect();
        if (!r.width || !r.height) return;
        p.el.style.setProperty('--mx', ((p.x - r.left) / r.width * 100).toFixed(2) + '%');
        p.el.style.setProperty('--my', ((p.y - r.top) / r.height * 100).toFixed(2) + '%');
      });
    }, { passive: true });
  }

  function bind() {
    window.addEventListener('hashchange', route);

    document.addEventListener('click', function (e) {
      var target = e.target;
      if (!target || typeof target.closest !== 'function') return;

      var favBtn = target.closest('[data-fav]');
      if (favBtn) {
        onFavClick(favBtn);
        return;
      }

      var queueBtn = target.closest('[data-queue-index]');
      if (queueBtn) {
        var index = Number(queueBtn.getAttribute('data-queue-index'));
        var st = window.MFPlayer.getState();
        if (st.queue[index]) window.MFPlayer.playAt(index);
        return;
      }

      var playBtn = target.closest('[data-play]');
      if (playBtn) {
        onPlayClick(playBtn);
        return;
      }

      var demoBtn = target.closest('[data-demo]');
      if (demoBtn) {
        setDemo(demoBtn.getAttribute('data-demo'));
        return;
      }

      var retryBtn = target.closest('[data-demo-retry]');
      if (retryBtn) {
        setDemo('loading');
        window.setTimeout(function () {
          setDemo('ready');
        }, 900);
        return;
      }

      var albumPlayBtn = target.closest('[data-play-album]');
      if (albumPlayBtn) {
        window.MFPlayer.playAll(
          SONGS.map(function (song) {
            return song.id;
          })
        );
        return;
      }

      var firstBtn = target.closest('[data-play-first]');
      if (firstBtn) {
        window.MFPlayer.playAll(
          SONGS.map(function (song) {
            return song.id;
          })
        );
        return;
      }

      var playlistBtn = target.closest('[data-playlist]');
      if (playlistBtn) {
        selectPlaylist(playlistBtn.getAttribute('data-playlist'));
        return;
      }

      var scrollBtn = target.closest('[data-scroll]');
      if (scrollBtn) {
        var section = document.getElementById(scrollBtn.getAttribute('data-scroll'));
        if (section) section.scrollIntoView({ behavior: 'smooth', block: 'start' });
        return;
      }

      var gotoBtn = target.closest('[data-goto]');
      if (gotoBtn) {
        location.hash = '#/' + gotoBtn.getAttribute('data-goto');
      }
    });

    document.addEventListener('mf:player', function (e) {
      var st = e.detail;
      paintTransport(st);

      if (st.reason === 'track') {
        paintPlayerAmbience(st.song);
        renderQueue(st);
        pulseCover();
        syncPlayingRows();
      } else if (st.reason === 'state') {
        syncPlayingRows();
      }
    });

    document.addEventListener('mf:library', function (e) {
      var type = e.detail && e.detail.type;
      if (type === 'favorites') {
        renderFavorites();
        syncFavButtons();
        renderHomeEntries();
      } else if (type === 'recents') {
        renderRecents();
        renderHomeEntries();
      }
    });

    document.addEventListener('visibilitychange', function () {
      document.documentElement.classList.toggle('is-hidden', document.hidden);
    });

    els.railToggle.addEventListener('click', toggleRail);
    els.railScrim.addEventListener('click', function () {
      setRail(false);
    });
    if (railMedia && railMedia.addEventListener) {
      railMedia.addEventListener('change', function () {
        /* 跨断点时回到该形态的默认态：桌面展开 / 窄屏收起 */
        setRail(!railIsDrawer());
      });
    }

    els.identifyBtn.addEventListener('click', function () {
      if (els.identifyBtn.classList.contains('is-listening')) return;
      els.identifyBtn.classList.add('is-listening');
      toast('正在聆听周围的声音…');
      window.clearTimeout(identifyTimer);
      identifyTimer = window.setTimeout(function () {
        els.identifyBtn.classList.remove('is-listening');
        toast('原型演示：未接入听歌识曲服务');
      }, 1800);
    });

    els.plPlayAll.addEventListener('click', function () {
      if (!currentPlaylistIds.length) return;
      window.MFPlayer.playAll(currentPlaylistIds);
    });

    els.playAllRecommend.addEventListener('click', function () {
      window.MFPlayer.playAll(
        SONGS.map(function (song) {
          return song.id;
        })
      );
    });

    els.dockMain.addEventListener('click', openPlayer);
    els.dockPlay.addEventListener('click', function () {
      window.MFPlayer.toggle();
    });
    els.dockPrev.addEventListener('click', function () {
      window.MFPlayer.prev();
    });
    els.dockNext.addEventListener('click', function () {
      window.MFPlayer.next();
    });

    els.playerClose.addEventListener('click', closePlayer);
    els.playerScrim.addEventListener('click', closePlayer);
    els.playerPlay.addEventListener('click', function () {
      window.MFPlayer.toggle();
    });
    els.playerPrev.addEventListener('click', function () {
      window.MFPlayer.prev();
    });
    els.playerNext.addEventListener('click', function () {
      window.MFPlayer.next();
    });
    els.playerQueueToggle.addEventListener('click', function () {
      var open = els.playerQueue.hidden;
      els.playerQueue.hidden = !open;
      els.playerQueueToggle.setAttribute('aria-expanded', open ? 'true' : 'false');
    });
    els.playerFav.addEventListener('click', function () {
      var st = window.MFPlayer.getState();
      if (!st.song) {
        toast('还没有正在播放的歌');
        return;
      }
      var added = window.MFLibrary.toggleFav(st.song.id);
      syncFavButtons();
      els.playerFav.classList.remove('is-popping');
      void els.playerFav.offsetWidth;
      els.playerFav.classList.add('is-popping');
      toast(added ? '已收藏《' + st.song.title + '》' : '已取消收藏');
    });

    els.playerRange.addEventListener('pointerdown', function () {
      seeking = true;
    });
    els.playerRange.addEventListener('input', function () {
      seeking = true;
      var st = window.MFPlayer.getState();
      var ratio = Number(els.playerRange.value) / 1000;
      els.playerRange.style.setProperty('--p', (ratio * 100).toFixed(2) + '%');
      setText(els.timeCurrent, fmt(ratio * st.duration));
    });
    els.playerRange.addEventListener('change', function () {
      var st = window.MFPlayer.getState();
      var ratio = Number(els.playerRange.value) / 1000;
      seeking = false;
      window.MFPlayer.seek(ratio * st.duration);
    });
    document.addEventListener('pointerup', function () {
      if (!seeking) return;
      var st = window.MFPlayer.getState();
      var ratio = Number(els.playerRange.value) / 1000;
      seeking = false;
      window.MFPlayer.seek(ratio * st.duration);
    });

    els.recentsClear.addEventListener('click', function () {
      if (!window.MFLibrary.getRecents().length) return;
      if (!clearArmed) {
        clearArmed = true;
        els.recentsClear.classList.add('is-confirm');
        setText(els.recentsClear, '确认清空');
        clearTimer = window.setTimeout(resetClear, 2600);
        return;
      }
      resetClear();
      window.MFLibrary.clearRecents();
      toast('最近播放已清空');
    });

    els.playerOpenSearch.addEventListener('click', openSearch);
    els.searchInput.addEventListener('input', function () {
      renderSearch(els.searchInput.value);
    });
    els.searchClear.addEventListener('click', function () {
      els.searchInput.value = '';
      renderSearch('');
      els.searchInput.focus({ preventScroll: true });
    });

    els.themeToggleDesktop.addEventListener('click', toggleTheme);

    document.addEventListener('keydown', function (e) {
      var target = e.target;
      var tag = (target.tagName || '').toLowerCase();
      var typing = tag === 'input' || tag === 'textarea' || target.isContentEditable;

      if (e.key === 'Escape') {
        if (!els.player.hidden) closePlayer();
        else if (currentView === 'search') location.hash = '#/recommend';
        else if (document.body.classList.contains('rail-open')) setRail(false);
        return;
      }

      if (typing) return;

      if (e.key === '/') {
        e.preventDefault();
        openSearch();
        return;
      }

      if (e.code === 'Space' || e.key === ' ') {
        e.preventDefault();
        window.MFPlayer.toggle();
        return;
      }

      if (!els.player.hidden) {
        var st = window.MFPlayer.getState();
        if (e.key === 'ArrowLeft') {
          e.preventDefault();
          window.MFPlayer.seek(st.position - 5);
        } else if (e.key === 'ArrowRight') {
          e.preventDefault();
          window.MFPlayer.seek(st.position + 5);
        }
      }
    });
  }

  /* ---------- 启动 ---------- */

  function setTodayLabel() {
    var now = new Date();
    var week = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'];
    setText(els.todayLabel, now.getMonth() + 1 + '月' + now.getDate() + '日 · ' + week[now.getDay()]);
  }

  function init() {
    els.playerFav.classList.add('fav-btn');
    els.playerQueueToggle.setAttribute('aria-expanded', 'false');
    els.railScrim.hidden = false;

    setTodayLabel();
    applyTheme(currentTheme(), false);

    renderHomeEntries();
    renderVinyls();
    selectPlaylist(currentPlaylistId);
    renderRecommend();
    renderFavorites();
    renderRecents();
    paintTransport(window.MFPlayer.getState());
    setRail(!railIsDrawer());

    bind();
    initGlassPointer();
    initPlayerDrag();
    route();
  }

  init();
})();
