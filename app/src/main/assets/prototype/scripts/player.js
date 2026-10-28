/* ==========================================================================
   播放状态机（模拟）：队列 / 索引 / 播放态 / 进度
   - 不做真实音频，仅维护可交互的状态与 200ms 低频进度
   - 事件：document 上冒泡 mf:player，detail.reason = 'track' | 'state' | 'time'
   ========================================================================== */
(function () {
  'use strict';

  var TICK_MS = 200;
  var TICK_SEC = TICK_MS / 1000;

  var queue = [];
  var index = -1;
  var playing = false;
  var position = 0;
  var duration = 0;
  var timer = null;

  var SONGS = (window.MF_DATA && window.MF_DATA.songs) || [];
  var byId = Object.create(null);
  SONGS.forEach(function (song) {
    byId[song.id] = song;
  });

  function current() {
    return index >= 0 && index < queue.length ? queue[index] : null;
  }

  function snapshot(reason) {
    var song = current();
    return {
      reason: reason,
      song: song,
      queue: queue.slice(),
      index: index,
      playing: playing,
      position: position,
      duration: duration,
      hasTrack: !!song
    };
  }

  function emit(reason) {
    document.dispatchEvent(
      new CustomEvent('mf:player', { detail: snapshot(reason) })
    );
  }

  function startTimer() {
    if (timer) return;
    timer = window.setInterval(tick, TICK_MS);
  }

  function stopTimer() {
    if (!timer) return;
    window.clearInterval(timer);
    timer = null;
  }

  function tick() {
    if (!playing) {
      stopTimer();
      return;
    }
    position = Math.min(duration, position + TICK_SEC);
    if (position >= duration) {
      advance(1);
      return;
    }
    emit('time');
  }

  function playAt(i) {
    if (!queue.length) return;
    index = ((i % queue.length) + queue.length) % queue.length;
    var song = queue[index];
    duration = song.duration;
    position = 0;
    playing = true;
    startTimer();
    if (window.MFLibrary) window.MFLibrary.recordPlay(song.id);
    emit('track');
  }

  /* 播放指定歌曲；ids 为可选队列（必须包含该曲，否则退化为单曲队列） */
  function playSong(id, ids) {
    var song = byId[id];
    if (!song) return;
    var list = [];
    if (Array.isArray(ids) && ids.length && ids.indexOf(id) !== -1) {
      ids.forEach(function (qid) {
        if (byId[qid] && list.indexOf(qid) === -1) list.push(qid);
      });
    }
    if (!list.length) list = [id];
    queue = list.map(function (qid) {
      return byId[qid];
    });
    playAt(queue.indexOf(song));
  }

  /* 快捷操作：i 为偏移（next=+1 / prev=-1） */
  function advance(step) {
    if (!queue.length) return;
    playAt(index + step);
  }

  function toggle() {
    if (!current()) return;
    if (!playing && position >= duration - 0.05) {
      playAt(index);
      return;
    }
    playing = !playing;
    if (playing) startTimer();
    else stopTimer();
    emit('state');
  }

  function seek(sec) {
    if (!current()) return;
    position = Math.max(0, Math.min(duration, Number(sec) || 0));
    emit('time');
  }

  function prev() {
    if (!current()) return;
    if (position > 3) {
      seek(0);
      return;
    }
    advance(-1);
  }

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) {
      stopTimer();
    } else if (playing) {
      startTimer();
    }
  });

  window.MFPlayer = {
    playSong: playSong,
    playAll: function (ids) {
      var list = (ids || []).filter(function (id) {
        return !!byId[id];
      });
      if (!list.length) return;
      playSong(list[0], list);
    },
    playAt: playAt,
    toggle: toggle,
    next: function () {
      advance(1);
    },
    prev: prev,
    seek: seek,
    current: current,
    getState: function () {
      return snapshot('read');
    }
  };
})();
