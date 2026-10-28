/* ==========================================================================
   收藏 / 最近播放：本地持久化（localStorage），与播放状态解耦
   事件：document 上冒泡 mf:library，detail.type = 'favorites' | 'recents'
   ========================================================================== */
(function () {
  'use strict';

  var FAV_KEY = 'mf.min.favorites.v1';
  var RECENT_KEY = 'mf.min.recents.v1';
  var RECENT_LIMIT = 50;

  var SONGS = (window.MF_DATA && window.MF_DATA.songs) || [];
  var byId = Object.create(null);
  SONGS.forEach(function (song) {
    byId[song.id] = song;
  });

  /* 读取时校验：必须是字符串、存在于曲库、且不重复（防止旧数据污染） */
  function readIds(key) {
    var raw;
    try {
      raw = JSON.parse(localStorage.getItem(key) || '[]');
    } catch (e) {
      return [];
    }
    if (!Array.isArray(raw)) return [];
    var seen = Object.create(null);
    return raw.filter(function (id) {
      if (typeof id !== 'string' || !byId[id] || seen[id]) return false;
      seen[id] = true;
      return true;
    });
  }

  function writeIds(key, ids) {
    try {
      localStorage.setItem(key, JSON.stringify(ids));
    } catch (e) {
      /* 隐私模式或空间不足时静默降级为内存态 */
    }
  }

  var favorites = readIds(FAV_KEY);
  var recents = readIds(RECENT_KEY);

  function toSongs(ids) {
    return ids.map(function (id) {
      return byId[id];
    });
  }

  function emit(type) {
    document.dispatchEvent(
      new CustomEvent('mf:library', { detail: { type: type } })
    );
  }

  window.MFLibrary = {
    isFav: function (id) {
      return favorites.indexOf(id) !== -1;
    },

    getFavoriteIds: function () {
      return favorites.slice();
    },

    getFavorites: function () {
      return toSongs(favorites);
    },

    /* 返回切换后的状态：true = 已收藏 */
    toggleFav: function (id) {
      if (!byId[id]) return false;
      var i = favorites.indexOf(id);
      var added;
      if (i === -1) {
        favorites.unshift(id);
        added = true;
      } else {
        favorites.splice(i, 1);
        added = false;
      }
      writeIds(FAV_KEY, favorites);
      emit('favorites');
      return added;
    },

    getRecentIds: function () {
      return recents.slice();
    },

    getRecents: function () {
      return toSongs(recents);
    },

    /* 同一首歌只保留最新一条，前插并截断到 50 */
    recordPlay: function (id) {
      if (!byId[id]) return;
      var i = recents.indexOf(id);
      if (i !== -1) recents.splice(i, 1);
      recents.unshift(id);
      if (recents.length > RECENT_LIMIT) recents.length = RECENT_LIMIT;
      writeIds(RECENT_KEY, recents);
      emit('recents');
    },

    clearRecents: function () {
      if (!recents.length) return;
      recents = [];
      writeIds(RECENT_KEY, recents);
      emit('recents');
    }
  };
})();
