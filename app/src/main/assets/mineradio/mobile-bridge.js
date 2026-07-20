// mobile-bridge.js — Capacitor Android API bridge
// Only activates when running inside Capacitor (window.Capacitor exists).
// Proxies window.fetch to redirect /api/* calls to external Meting API.
// Desktop Electron: this entire script is a no-op.
(function() {
  'use strict';
  if (!window.Capacitor) return;

  var METING_API = 'https://meting.mikus.ink/api';
  var originalFetch = window.fetch;

  // ---------- helpers ----------

  function jsonResponse(obj, status) {
    return new Response(JSON.stringify(obj), {
      status: status || 200,
      headers: { 'Content-Type': 'application/json' }
    });
  }

  function metingUrl(server, type, id) {
    return METING_API + '?server=' + encodeURIComponent(server) + '&type=' + encodeURIComponent(type) + '&id=' + encodeURIComponent(id);
  }

  function extractIdFromMetingUrl(url) {
    var m = String(url || '').match(/[?&]id=(\d+)/);
    return m ? m[1] : '';
  }

  function parseQuery(url) {
    var q = {};
    try {
      var s = url.indexOf('?');
      if (s < 0) return q;
      String(url.substring(s + 1)).split('&').forEach(function(pair) {
        var kv = pair.split('=');
        var k = decodeURIComponent(kv[0]);
        var v = kv.length > 1 ? decodeURIComponent(kv[1]) : '';
        if (!q[k]) q[k] = v;
        else if (Array.isArray(q[k])) q[k].push(v);
        else q[k] = [q[k], v];
      });
    } catch (e) {}
    return q;
  }

  // ---------- Meting format -> frontend format ----------

  function mapMetingSong(item, server) {
    var id = extractIdFromMetingUrl(item.url);
    return {
      provider: server === 'tencent' ? 'qq' : 'netease',
      source: server === 'tencent' ? 'qq' : 'netease',
      type: 'song',
      id: id || '',
      mid: server === 'tencent' ? id : '',
      name: item.title || '',
      artist: item.author || '',
      album: item.album || '',
      cover: item.pic || '',
      fee: 0,
      duration: 0
    };
  }

  function mapMetingPlaylist(item) {
    var id = extractIdFromMetingUrl(item.url) || '';
    return {
      provider: 'netease',
      source: 'netease',
      type: 'playlist',
      id: id,
      name: item.title || '',
      cover: item.pic || '',
      artist: item.author || '',
      trackCount: 0
    };
  }

  // ---------- API handlers ----------

  async function handleSearch(q) {
    var limit = Number(q.limit) || 18;
    var kw = q.keywords || '';
    if (!kw) return jsonResponse({ songs: [] });

    try {
      var resp = await originalFetch(metingUrl('netease', 'search', kw));
      var data = await resp.json();
      if (!Array.isArray(data)) return jsonResponse({ songs: [] });
      var songs = data.slice(0, limit).map(function(item) { return mapMetingSong(item, 'netease'); });
      return jsonResponse({ songs: songs });
    } catch (e) {
      return jsonResponse({ songs: [], error: e.message }, 500);
    }
  }

  async function handleQQSearch(q) {
    return jsonResponse({ provider: 'qq', songs: [] });
  }

  async function handleSongUrl(q) {
    var id = q.id || '';
    if (!id) return jsonResponse({ url: null, playable: false, error: 'Missing id' }, 400);
    try {
      var audioUrl = await metingResolveUrl('netease', id);
      if (audioUrl) {
        return jsonResponse({ url: audioUrl, trial: false, playable: true, level: 'exhigh', quality: '极高', requestedQuality: 'exhigh' });
      }
      return jsonResponse({ url: null, playable: false, reason: 'no_url' });
    } catch (e) {
      return jsonResponse({ url: null, playable: false, error: e.message }, 500);
    }
  }

  async function handleQQSongUrl(q) {
    var mid = q.mid || q.id || '';
    if (!mid) return jsonResponse({ provider: 'qq', url: '', playable: false, error: 'MISSING_MID' }, 400);
    try {
      var audioUrl = await metingResolveUrl('tencent', mid);
      if (audioUrl) {
        return jsonResponse({ provider: 'qq', url: audioUrl, trial: false, playable: true, level: 'exhigh', quality: '极高', requestedQuality: 'exhigh' });
      }
      return jsonResponse({ provider: 'qq', url: '', playable: false, error: 'QQ_URL_UNAVAILABLE' });
    } catch (e) {
      return jsonResponse({ provider: 'qq', url: '', playable: false, error: e.message }, 500);
    }
  }

  async function handleLyric(q) {
    var id = q.id || '';
    if (!id) return jsonResponse({ error: 'Missing id', lyric: '' }, 400);
    try {
      var resp = await originalFetch(metingUrl('netease', 'lrc', id));
      var text = await resp.text();
      return jsonResponse({ lyric: text, tlyric: '', yrc: '', source: 'meting' });
    } catch (e) {
      return jsonResponse({ error: e.message, lyric: '' }, 500);
    }
  }

  async function handleQQLyric(q) {
    var mid = q.mid || q.songmid || '';
    if (!mid) return jsonResponse({ provider: 'qq', error: 'Missing mid', lyric: '' }, 400);
    try {
      var resp = await originalFetch(metingUrl('tencent', 'lrc', mid));
      var text = await resp.text();
      return jsonResponse({ provider: 'qq', lyric: text, tlyric: '', yrc: '', qrc: '', source: 'meting' });
    } catch (e) {
      return jsonResponse({ provider: 'qq', error: e.message, lyric: '' }, 500);
    }
  }

  async function handlePlaylistTracks(q) {
    var id = q.id || '';
    if (!id) return jsonResponse({ songs: [], error: 'Missing id' }, 400);
    try {
      var resp = await originalFetch(metingUrl('netease', 'playlist', id));
      var data = await resp.json();
      if (!Array.isArray(data)) return jsonResponse({ songs: [] });
      var songs = data.map(function(item) { return mapMetingSong(item, 'netease'); });
      return jsonResponse({ songs: songs });
    } catch (e) {
      return jsonResponse({ songs: [], error: e.message }, 500);
    }
  }

  async function handleArtistSongs(q) {
    var id = q.id || '';
    if (!id) return jsonResponse({ songs: [] });
    try {
      var resp = await originalFetch(metingUrl('netease', 'artist', id));
      var data = await resp.json();
      if (!Array.isArray(data)) return jsonResponse({ songs: [] });
      var songs = data.map(function(item) { return mapMetingSong(item, 'netease'); });
      return jsonResponse({ songs: songs });
    } catch (e) {
      return jsonResponse({ songs: [], error: e.message }, 500);
    }
  }

  function handleAudio(q) {
    var audioUrl = q.url || '';
    if (!audioUrl) return Promise.resolve(new Response('Missing url', { status: 400 }));
    // On Android, try direct fetch (allowNavigation should handle CORS)
    return originalFetch(audioUrl, { mode: 'cors' });
  }

  // Resolve Meting type=url -> actual audio URL (follow 302 redirect)
  function metingResolveUrl(server, id) {
    return new Promise(function(resolve, reject) {
      var targetUrl = metingUrl(server, 'url', id);
      var xhr = new XMLHttpRequest();
      xhr.open('GET', targetUrl, true);
      xhr.timeout = 10000;
      xhr.onload = function() {
        if (xhr.status >= 300 && xhr.status < 400) {
          var loc = xhr.getResponseHeader('Location');
          if (loc) { resolve(loc); return; }
        }
        if (xhr.status >= 200 && xhr.status < 300) {
          var text = (xhr.responseText || '').trim();
          if (/^https?:\/\//i.test(text)) { resolve(text); return; }
        }
        resolve('');
      };
      xhr.onerror = function() { resolve(''); };
      xhr.ontimeout = function() { resolve(''); };
      xhr.send();
    });
  }

  // ---------- Unavailable API stubs ----------

  function loginUnavailable() {
    return jsonResponse({ loggedIn: false, isVip: false, isSvip: false, vipType: 0, vipLevel: 'none', vipLabel: '未登录' });
  }

  function emptyResult(extra) {
    var obj = Object.assign({ error: 'unavailable_on_mobile' }, extra || {});
    return jsonResponse(obj);
  }

  // ---------- Route dispatcher ----------

  function matchRoute(pathname) {
    if (pathname === '/api/search') return handleSearch;
    if (pathname === '/api/qq/search') return handleQQSearch;
    if (pathname === '/api/song/url') return handleSongUrl;
    if (pathname === '/api/qq/song/url') return handleQQSongUrl;
    if (pathname === '/api/lyric') return handleLyric;
    if (pathname === '/api/qq/lyric') return handleQQLyric;
    if (pathname === '/api/playlist/tracks') return handlePlaylistTracks;
    if (pathname === '/api/artist/songs') return handleArtistSongs;
    if (pathname === '/api/audio') return handleAudio;
    // Login/status stubs
    if (pathname === '/api/login/status') return function() { return Promise.resolve(loginUnavailable()); };
    if (pathname === '/api/qq/login/status') return function() { return Promise.resolve(jsonResponse({ provider: 'qq', loggedIn: false })); };
    // Cover: redirect to direct URL
    if (pathname === '/api/cover') return function(q) { return Promise.resolve(originalFetch(q.url || '')); };
    return null;
  }

  // ---------- fetch proxy ----------

  window.fetch = function(input, init) {
    var url = typeof input === 'string' ? input : (input instanceof Request ? input.url : String(input));

    // Only intercept /api/ calls
    if (url.charAt(0) === '/' && url.indexOf('/api/') === 0) {
      var pn = url.split('?')[0];
      var handler = matchRoute(pn);
      if (handler) {
        var q = parseQuery(url);
        return handler(q);
      }
      // Unknown /api/ route: return empty response
      console.warn('[mobile-bridge] unhandled API:', pn);
      return Promise.resolve(jsonResponse({ error: 'unavailable_on_mobile' }));
    }

    return originalFetch.apply(this, arguments);
  };

  console.log('[mobile-bridge] Activated — API calls redirected to Meting');
})();
