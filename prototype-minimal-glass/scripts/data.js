/* ==========================================================================
   模拟曲库：无网络、无音频、无图片。
   封面由纯 CSS 渐变 + 几何 motif 绘制，颜色来自每首曲目的 c[3]。
   黑白铁律只约束页面基底；封面是用户内容，按真实专辑的用色处理。
   ========================================================================== */
(function () {
  'use strict';

  window.MF_DATA = {
    songs: [
      {
        id: 's01',
        title: '夜航星图',
        artist: '林知夏',
        album: '长夜拾光',
        duration: 228,
        c: ['#101a33', '#2f4f8a', '#dfe8ff'],
        motif: 'ring'
      },
      {
        id: 's02',
        title: '玻璃海',
        artist: '沈屿',
        album: '潮汐备忘',
        duration: 252,
        c: ['#0b2b33', '#1f7a8c', '#cfeef2'],
        motif: 'sun'
      },
      {
        id: 's03',
        title: '山雾来信',
        artist: '白鹿川',
        album: '山雾来信',
        duration: 206,
        c: ['#1e2b22', '#5c7a63', '#e8efe6'],
        motif: 'line'
      },
      {
        id: 's04',
        title: '午后三点半',
        artist: '陈栖',
        album: '慢速生活',
        duration: 178,
        c: ['#3a2a12', '#c08a3e', '#f7e5c3'],
        motif: 'sun'
      },
      {
        id: 's05',
        title: '橘色晚风',
        artist: '苏晚',
        album: '城南旧事',
        duration: 214,
        c: ['#3a1512', '#d05a3c', '#f9d9c6'],
        motif: 'ring'
      },
      {
        id: 's06',
        title: '逆光散步',
        artist: '何嘉树',
        album: '逆光散步',
        duration: 242,
        c: ['#2b1e10', '#a8742a', '#ffe3ae'],
        motif: 'line'
      },
      {
        id: 's07',
        title: '纸飞机航线',
        artist: '江野',
        album: '少年游',
        duration: 192,
        c: ['#123047', '#3d8ec4', '#dff1fb'],
        motif: 'sun'
      },
      {
        id: 's08',
        title: '深海电台',
        artist: '顾南声',
        album: '深海电台',
        duration: 276,
        c: ['#050f2e', '#1b4b8f', '#8fc6ff'],
        motif: 'ring'
      },
      {
        id: 's09',
        title: '雨停之后',
        artist: '温言',
        album: '雨停之后',
        duration: 200,
        c: ['#1c2530', '#5b7d96', '#dbe8f0'],
        motif: 'line'
      },
      {
        id: 's10',
        title: '旧城胶片',
        artist: '李拾安',
        album: '旧城胶片',
        duration: 236,
        c: ['#2a1a0e', '#9a6b3f', '#e6d3b3'],
        motif: 'sun'
      },
      {
        id: 's11',
        title: '星河摆渡',
        artist: '夜航员',
        album: '星河摆渡',
        duration: 260,
        c: ['#1a1230', '#6b3fa0', '#e2c9ff'],
        motif: 'ring'
      },
      {
        id: 's12',
        title: '归途有风',
        artist: '许青山',
        album: '归途有风',
        duration: 224,
        c: ['#331a15', '#b4513a', '#f6d3b8'],
        motif: 'line'
      }
    ],

    /* 应用内推荐歌单：只引用 songs 的 id，曲目信息不重复存一份。 */
    playlists: [
      {
        id: 'pl-night',
        name: '夜航',
        desc: '适合深夜的一段航行：星图、深海与摆渡的灯。',
        c: ['#101a33', '#2f4f8a', '#dfe8ff'],
        tracks: ['s01', 's08', 's11', 's09']
      },
      {
        id: 'pl-afternoon',
        name: '城南午后',
        desc: '把下午放慢一点：橘色晚风、旧胶片与三点半的光。',
        c: ['#3a1512', '#d05a3c', '#f9d9c6'],
        tracks: ['s05', 's04', 's10', 's06']
      },
      {
        id: 'pl-sea',
        name: '海与山',
        desc: '从潮汐备忘走到山雾来信，风一直在路上。',
        c: ['#0b2b33', '#1f7a8c', '#cfeef2'],
        tracks: ['s02', 's03', 's07', 's12']
      }
    ]
  };
})();
