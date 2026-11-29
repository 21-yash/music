(function () {
  'use strict';

  var toastEl = document.getElementById('toast');
  var toastTimer = null;

  window.showToast = function (msg) {
    if (!toastEl) return;
    toastEl.textContent = msg;
    toastEl.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      toastEl.classList.remove('show');
    }, 2400);
  };

  /* ─── Mobile Drawer ──────────────────────────────────────────────────── */
  var menuBtn = document.getElementById('menu-toggle');
  var drawer = document.getElementById('mobile-drawer');
  var savedScrollY = 0;

  function setDrawer(open) {
    if (!menuBtn || !drawer) return;
    var wasOpen = drawer.classList.contains('open');
    drawer.classList.toggle('open', open);
    drawer.setAttribute('aria-hidden', open ? 'false' : 'true');
    menuBtn.setAttribute('aria-expanded', open ? 'true' : 'false');

    if (open && !wasOpen) {
      savedScrollY = window.scrollY || window.pageYOffset || 0;
      document.body.style.top = -savedScrollY + 'px';
      document.documentElement.classList.add('drawer-open');
    } else if (!open && wasOpen) {
      document.documentElement.classList.remove('drawer-open');
      document.body.style.top = '';
      window.scrollTo({ top: savedScrollY, behavior: 'instant' });
    }
  }

  if (menuBtn && drawer) {
    menuBtn.addEventListener('click', function () {
      var isOpen = drawer.classList.contains('open');
      setDrawer(!isOpen);
    });

    drawer.querySelectorAll('a').forEach(function (link) {
      link.addEventListener('click', function () {
        setDrawer(false);
      });
    });

    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape' && drawer.classList.contains('open')) {
        setDrawer(false);
        menuBtn.focus();
      }
    });
  }

  /* ─── Single-Track Audio + Word-Sync Lyrics Preview ──────────────────── */
  var audio = document.getElementById('audio-player');
  var playerCard = document.getElementById('audio-panel');
  var playBtn = document.getElementById('btn-play');
  var restartBtn = document.getElementById('btn-restart');
  var skipBtn = document.getElementById('btn-skip');
  var scrubberHit = document.getElementById('scrubber');
  var scrubberFill = document.getElementById('scrubber-fill');
  var timeCurrent = document.getElementById('time-current');
  var timeTotal = document.getElementById('time-total');
  var lyricsScroll = document.getElementById('lyrics-container');
  var currentLineIndex = -1;

  var LYRICS = [
    { time: 9.76, words: [{ t: 9.76, w: "Mujhko" }, { t: 13.28, w: "itna" }, { t: 13.90, w: "bataaye" }, { t: 15.08, w: "koyi" }] },
    { time: 19.26, words: [{ t: 19.26, w: "Kaise" }, { t: 19.92, w: "tujh" }, { t: 20.86, w: "se" }, { t: 23.46, w: "dil" }, { t: 23.78, w: "na" }, { t: 24.12, w: "lagaaye" }, { t: 25.32, w: "koyi" }] },
    { time: 30.14, words: [{ t: 30.14, w: "Rabba" }, { t: 30.74, w: "ne" }, { t: 31.72, w: "tujhko" }, { t: 32.36, w: "banaane" }, { t: 33.30, w: "mein" }] },
    { time: 34.28, words: [{ t: 34.28, w: "Kar" }, { t: 34.64, w: "di" }, { t: 34.92, w: "hain" }, { t: 35.20, w: "husn" }, { t: 35.88, w: "ki" }, { t: 36.86, w: "khali" }, { t: 37.48, w: "tijoriyaan" }] },
    { time: 40.36, words: [{ t: 40.36, w: "Kaajal" }, { t: 41.04, w: "ki" }, { t: 41.96, w: "siyaahi" }, { t: 42.88, w: "se" }, { t: 43.22, w: "likhi" }] },
    { time: 44.48, words: [{ t: 44.48, w: "Hain" }, { t: 44.80, w: "tune" }, { t: 45.40, w: "jaane" }, { t: 46.38, w: "kitno" }, { t: 47.06, w: "ki" }, { t: 47.36, w: "love" }, { t: 47.90, w: "storiyan" }] },
    { time: 49.60, words: [{ t: 49.60, w: "Kesariya" }, { t: 50.48, w: "tera" }, { t: 51.66, w: "ishq" }, { t: 52.08, w: "hai," }, { t: 52.44, w: "piya" }] },
    { time: 54.40, words: [{ t: 54.40, w: "Rang" }, { t: 55.02, w: "jaaun" }, { t: 55.76, w: "jo" }, { t: 55.98, w: "main" }, { t: 56.78, w: "haath" }, { t: 57.38, w: "lagaaun" }] },
    { time: 58.54, words: [{ t: 58.54, w: "Din" }, { t: 58.86, w: "beete" }, { t: 59.50, w: "saara" }, { t: 60.46, w: "teri" }, { t: 60.96, w: "fikr" }, { t: 61.42, w: "mein" }] },
    { time: 63.36, words: [{ t: 63.36, w: "Rain" }, { t: 63.94, w: "saari" }, { t: 64.60, w: "teri" }, { t: 65.58, w: "khair" }, { t: 66.32, w: "manaaun" }] },
    { time: 70.06, words: [{ t: 70.06, w: "Kesariya" }, { t: 70.96, w: "tera" }, { t: 72.08, w: "ishq" }, { t: 72.50, w: "hai," }, { t: 72.86, w: "piya" }] },
    { time: 74.82, words: [{ t: 74.82, w: "Rang" }, { t: 75.48, w: "jaaun" }, { t: 76.20, w: "jo" }, { t: 76.42, w: "main" }, { t: 77.16, w: "haath" }, { t: 77.80, w: "lagaaun" }] },
    { time: 78.98, words: [{ t: 78.98, w: "Din" }, { t: 79.28, w: "beete" }, { t: 79.92, w: "saara" }, { t: 80.88, w: "teri" }, { t: 81.34, w: "fikr" }, { t: 81.82, w: "mein" }] },
    { time: 83.76, words: [{ t: 83.76, w: "Rain" }, { t: 84.36, w: "saari" }, { t: 85.02, w: "teri" }, { t: 86.00, w: "khair" }, { t: 86.78, w: "manaaun" }] },
    { time: 117.88, words: [{ t: 117.88, w: "Patjhad" }, { t: 118.54, w: "ke" }, { t: 118.86, w: "mausam" }, { t: 119.52, w: "mein" }, { t: 119.84, w: "bhi" }, { t: 120.44, w: "rangi" }, { t: 121.04, w: "chanaaron" }, { t: 122.06, w: "jaisi" }] },
    { time: 123.04, words: [{ t: 123.04, w: "Jhanke" }, { t: 123.56, w: "sannaaton" }, { t: 124.62, w: "mein" }, { t: 124.92, w: "tu" }, { t: 125.58, w: "veena" }, { t: 126.16, w: "ke" }, { t: 126.50, w: "taaron" }, { t: 127.16, w: "jaisi" }] },
    { time: 132.54, words: [{ t: 132.54, w: "Mmm," }, { t: 133.18, w: "sadiyon" }, { t: 133.84, w: "se" }, { t: 134.20, w: "bhi" }, { t: 134.46, w: "lambi" }, { t: 134.96, w: "ye" }, { t: 135.78, w: "mann" }, { t: 136.10, w: "ki" }, { t: 136.46, w: "amaavasein" }, { t: 137.66, w: "hain" }] },
    { time: 138.42, words: [{ t: 138.42, w: "Aur" }, { t: 138.62, w: "tu" }, { t: 138.96, w: "phuljhadiyon" }, { t: 139.96, w: "waale" }, { t: 140.82, w: "tyohaaron" }, { t: 141.84, w: "jaisi" }] },
    { time: 142.42, words: [{ t: 142.42, w: "Chanda" }, { t: 143.16, w: "bhi" }, { t: 144.06, w: "deewaana" }, { t: 145.04, w: "hai" }, { t: 145.24, w: "tera" }] },
    { time: 146.62, words: [{ t: 146.62, w: "Jalti" }, { t: 147.30, w: "hain" }, { t: 147.54, w: "tujhse" }, { t: 149.18, w: "saari" }, { t: 149.80, w: "chakoriyaan" }] },
    { time: 152.68, words: [{ t: 152.68, w: "Kaajal" }, { t: 153.34, w: "ki" }, { t: 154.28, w: "siyaahi" }, { t: 155.20, w: "se" }, { t: 155.54, w: "likhi" }] },
    { time: 156.84, words: [{ t: 156.84, w: "Hain" }, { t: 157.16, w: "tune" }, { t: 157.76, w: "jaane" }, { t: 158.72, w: "kitnon" }, { t: 159.38, w: "ki" }, { t: 159.72, w: "love" }, { t: 160.22, w: "storiyan" }] },
    { time: 164.48, words: [{ t: 164.48, w: "Kesariya" }, { t: 165.38, w: "tera" }, { t: 166.54, w: "ishq" }, { t: 166.94, w: "hai," }, { t: 167.32, w: "piya" }] },
    { time: 169.32, words: [{ t: 169.32, w: "Rang" }, { t: 169.93, w: "jaaun" }, { t: 170.65, w: "jo" }, { t: 170.88, w: "main" }, { t: 171.66, w: "haath" }, { t: 172.28, w: "lagaaun" }] },
    { time: 173.43, words: [{ t: 173.43, w: "Din" }, { t: 173.78, w: "beete" }, { t: 174.38, w: "saara" }, { t: 175.32, w: "teri" }, { t: 175.88, w: "fikr" }, { t: 176.41, w: "mein" }] },
    { time: 178.22, words: [{ t: 178.22, w: "Rain" }, { t: 178.84, w: "saari" }, { t: 179.50, w: "teri" }, { t: 180.47, w: "khair" }, { t: 181.21, w: "manaaun" }] },
    { time: 184.97, words: [{ t: 184.97, w: "Kesariya" }, { t: 185.84, w: "tera" }, { t: 186.99, w: "ishq" }, { t: 187.38, w: "hai," }, { t: 187.76, w: "piya," }] },
    { time: 189.72, words: [{ t: 189.72, w: "Rang" }, { t: 190.34, w: "jaaun" }, { t: 191.10, w: "jo" }, { t: 191.31, w: "main" }, { t: 192.04, w: "haath" }, { t: 192.72, w: "lagaaun" }] },
    { time: 193.87, words: [{ t: 193.87, w: "Din" }, { t: 194.19, w: "beete" }, { t: 195.13, w: "saara" }, { t: 195.81, w: "teri" }, { t: 196.28, w: "fikr" }, { t: 196.81, w: "mein" }] },
    { time: 198.66, words: [{ t: 198.66, w: "Rain" }, { t: 199.26, w: "saari" }, { t: 199.93, w: "teri" }, { t: 200.87, w: "khair" }, { t: 201.66, w: "manaaun" }] },
    { time: 213.07, words: [{ t: 213.07, w: "Kesariya" }, { t: 213.35, w: "tera" }, { t: 213.59, w: "ishq" }, { t: 213.75, w: "hai," }, { t: 214.03, w: "piya," }, { t: 214.71, w: "ishq" }, { t: 214.95, w: "hai," }, { t: 215.09, w: "piya" }] },
    { time: 215.45, words: [{ t: 215.45, w: "Kesariya" }, { t: 215.89, w: "tera" }, { t: 216.03, w: "ishq" }, { t: 216.39, w: "hai," }, { t: 216.75, w: "piya," }, { t: 217.27, w: "ishq" }, { t: 217.85, w: "hai," }, { t: 218.17, w: "piya" }] },
    { time: 218.43, words: [{ t: 218.43, w: "Piya," }, { t: 218.67, w: "ishq" }, { t: 218.83, w: "hai," }, { t: 219.41, w: "piya," }, { t: 219.85, w: "ishq" }, { t: 220.05, w: "hai," }, { t: 220.19, w: "piya" }] },
    { time: 220.41, words: [{ t: 220.41, w: "Kesariya" }, { t: 220.89, w: "tera" }, { t: 221.15, w: "ishq" }, { t: 221.51, w: "hai," }, { t: 221.67, w: "piya" }] },
    { time: 223.13, words: [{ t: 223.13, w: "Rang" }, { t: 223.33, w: "jaaun" }, { t: 223.71, w: "jo" }, { t: 223.93, w: "main" }, { t: 224.23, w: "haath" }, { t: 224.75, w: "lagaaun" }] }
  ];

  function formatTime(sec) {
    if (!isFinite(sec) || sec < 0) return '0:00';
    var m = Math.floor(sec / 60);
    var s = Math.floor(sec % 60);
    return m + ':' + (s < 10 ? '0' : '') + s;
  }

  function renderLyrics() {
    if (!lyricsScroll) return;
    lyricsScroll.innerHTML = '';
    LYRICS.forEach(function (line, idx) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'lyric-line';
      btn.dataset.idx = String(idx);
      btn.setAttribute('aria-label', 'Jump to lyric at ' + formatTime(line.time));

      line.words.forEach(function (wd) {
        var span = document.createElement('span');
        span.className = 'lyric-word';
        span.dataset.t = String(wd.t);
        span.textContent = wd.w;
        btn.appendChild(span);
        btn.appendChild(document.createTextNode(' '));
      });

      btn.addEventListener('click', function () {
        seekTo(line.time);
      });

      lyricsScroll.appendChild(btn);
    });
  }

  function updateScrubber() {
    if (!audio || !scrubberFill || !scrubberHit) return;
    var dur = audio.duration && isFinite(audio.duration) ? audio.duration : 268;
    var cur = audio.currentTime || 0;
    var pct = Math.max(0, Math.min(100, (cur / dur) * 100));
    scrubberFill.style.width = pct + '%';
    scrubberHit.setAttribute('aria-valuemax', String(Math.round(dur)));
    scrubberHit.setAttribute('aria-valuenow', String(Math.round(cur)));
    if (timeCurrent) timeCurrent.textContent = formatTime(cur);
    if (timeTotal) timeTotal.textContent = formatTime(dur);
  }

  function scrollLyricIntoPanel(el) {
    if (!lyricsScroll || !el) return;
    var cRect = lyricsScroll.getBoundingClientRect();
    var eRect = el.getBoundingClientRect();
    var targetTop = lyricsScroll.scrollTop + (eRect.top - cRect.top) - cRect.height / 2 + eRect.height / 2;
    lyricsScroll.scrollTo({ top: Math.max(0, targetTop), behavior: 'smooth' });
  }

  function updateLyricsSync() {
    if (!audio || !lyricsScroll) return;
    var cur = audio.currentTime || 0;
    var activeIdx = -1;

    for (var i = 0; i < LYRICS.length; i++) {
      if (cur >= LYRICS[i].time - 0.25) {
        activeIdx = i;
      } else {
        break;
      }
    }

    if (activeIdx !== currentLineIndex) {
      currentLineIndex = activeIdx;
      var lines = lyricsScroll.querySelectorAll('.lyric-line');
      lines.forEach(function (el, idx) {
        var on = idx === currentLineIndex;
        el.classList.toggle('active', on);
        if (on) scrollLyricIntoPanel(el);
      });
    }

    if (currentLineIndex >= 0) {
      var activeEl = lyricsScroll.children[currentLineIndex];
      if (activeEl) {
        var words = activeEl.querySelectorAll('.lyric-word');
        words.forEach(function (wSpan, wIdx) {
          var wt = parseFloat(wSpan.dataset.t);
          var nextWt = words[wIdx + 1] ? parseFloat(words[wIdx + 1].dataset.t) : wt + 1.2;
          wSpan.classList.toggle('passed', cur >= wt);
          wSpan.classList.toggle('current', cur >= wt && cur < nextWt);
        });
      }
    }
  }

  function seekTo(sec) {
    if (!audio) return;
    var dur = audio.duration && isFinite(audio.duration) ? audio.duration : 268;
    audio.currentTime = Math.max(0, Math.min(dur, sec));
    if (audio.paused) {
      var p = audio.play();
      if (p && p.catch) p.catch(function () {});
    }
    updateScrubber();
    updateLyricsSync();
  }

  function scrubFromClientX(clientX) {
    if (!scrubberHit || !audio) return;
    var rect = scrubberHit.getBoundingClientRect();
    var pct = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
    var dur = audio.duration && isFinite(audio.duration) ? audio.duration : 268;
    audio.currentTime = pct * dur;
    updateScrubber();
    updateLyricsSync();
  }

  if (audio && playerCard && playBtn) {
    renderLyrics();
    updateScrubber();

    audio.addEventListener('timeupdate', function () {
      updateScrubber();
      updateLyricsSync();
    });

    audio.addEventListener('loadedmetadata', updateScrubber);

    audio.addEventListener('play', function () {
      playerCard.classList.add('is-playing');
      playBtn.setAttribute('aria-label', 'Pause preview');
    });

    audio.addEventListener('pause', function () {
      playerCard.classList.remove('is-playing');
      playBtn.setAttribute('aria-label', 'Play preview');
    });

    audio.addEventListener('ended', function () {
      playerCard.classList.remove('is-playing');
      playBtn.setAttribute('aria-label', 'Play preview');
    });

    playBtn.addEventListener('click', function () {
      if (audio.paused) {
        var p = audio.play();
        if (p && p.catch) {
          p.catch(function () {
            window.showToast('Audio preview unavailable offline');
          });
        }
      } else {
        audio.pause();
      }
    });

    if (restartBtn) {
      restartBtn.addEventListener('click', function () {
        seekTo(0);
        window.showToast('Restarted Kesariya preview');
      });
    }

    if (skipBtn) {
      skipBtn.addEventListener('click', function () {
        window.showToast('No more tracks in preview');
      });
    }

    if (scrubberHit) {
      var dragging = false;
      scrubberHit.addEventListener('pointerdown', function (e) {
        dragging = true;
        scrubberHit.setPointerCapture(e.pointerId);
        scrubFromClientX(e.clientX);
      });
      scrubberHit.addEventListener('pointermove', function (e) {
        if (dragging) scrubFromClientX(e.clientX);
      });
      scrubberHit.addEventListener('pointerup', function () {
        dragging = false;
      });
      scrubberHit.addEventListener('keydown', function (e) {
        if (e.key === 'ArrowRight') {
          e.preventDefault();
          seekTo((audio.currentTime || 0) + 5);
        } else if (e.key === 'ArrowLeft') {
          e.preventDefault();
          seekTo((audio.currentTime || 0) - 5);
        }
      });
    }
  }

  /* ─── Jam Room Preview Actions ──────────────────────────────────────── */
  var copyCodeBtn = document.getElementById('copy-room-code');
  var copyInviteBtn = document.getElementById('copy-invite-link');
  var queueItems = document.querySelectorAll('.queue-item');

  if (copyCodeBtn) {
    copyCodeBtn.addEventListener('click', function () {
      if (navigator.clipboard) {
        navigator.clipboard.writeText('K7M2').catch(function () {});
      }
      window.showToast('Copied preview room code: K7M2');
    });
  }

  if (copyInviteBtn) {
    copyInviteBtn.addEventListener('click', function () {
      var url = 'https://21yash.online/jam/K7M2';
      if (navigator.clipboard) {
        navigator.clipboard.writeText(url).catch(function () {});
      }
      window.showToast('Copied invite URL: 21yash.online/jam/K7M2');
    });
  }

  queueItems.forEach(function (item) {
    item.addEventListener('click', function () {
      queueItems.forEach(function (q) {
        q.classList.remove('active');
        q.setAttribute('aria-pressed', 'false');
      });
      item.classList.add('active');
      item.setAttribute('aria-pressed', 'true');
      var title = item.querySelector('.queue-title');
      if (title) {
        window.showToast('Jam queue preview: ' + title.textContent);
      }
    });
  });

  /* ─── Cricket Ball-by-Ball Preview Inspector ────────────────────────── */
  var ballBtns = document.querySelectorAll('.ball-btn');
  var commentaryBox = document.getElementById('ball-commentary');

  ballBtns.forEach(function (btn) {
    btn.addEventListener('click', function () {
      ballBtns.forEach(function (b) {
        b.classList.remove('selected');
        b.setAttribute('aria-pressed', 'false');
      });
      btn.classList.add('selected');
      btn.setAttribute('aria-pressed', 'true');
      if (commentaryBox && btn.dataset.note) {
        commentaryBox.innerHTML = '<strong>' + btn.dataset.ball + '</strong> · ' + btn.dataset.note;
      }
    });
  });
})();
