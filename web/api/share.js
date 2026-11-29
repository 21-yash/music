function upgradeImageUrl(url) {
  if (!url) return '';
  return url
    .replace(/([-_/])(?:50x50|150x150|250x250|350x350)\b/g, '$1500x500')
    .replace(/\b(?:50x50|150x150|250x250|350x350)\b/g, '500x500');
}

function getThumbnailUrl(url) {
  if (!url) return '';
  return url
    .replace(/([-_/])(?:50x50|150x150|350x350|500x500)\b/g, '$1250x250')
    .replace(/\b(?:50x50|150x150|350x350|500x500)\b/g, '250x250');
}

export default async function handler(req, res) {
  let { type = 'track', id = '', title: qTitle, artist: qArtist, img: qImg, dur: qDur } = req.query;

  if (type === 'song') type = 'track';

  const allowedTypes = new Set(['track', 'playlist', 'album', 'artist', 'jam']);
  if (!allowedTypes.has(type)) type = 'track';

  const defaultsByType = {
    playlist: ['Featured Playlist', 'Curated Collection'],
    artist: ['Artist Profile', 'Verified Artist'],
    album: ['Album Preview', 'Synq'],
    jam: [id ? `Jam Room ${id}` : 'Synq Jam Room', 'Synchronized group listening'],
    track: ['Track Preview', 'Synq']
  };

  let [title, artist] = defaultsByType[type];
  if (qTitle) title = qTitle;
  if (qArtist) artist = qArtist;

  let album = '';
  let year = '';
  let imageUrl = qImg || 'https://21yash.online/logo.png';
  let durationSeconds = parseInt(qDur || '0', 10) || 0;
  let playlistSongs = [];
  let playlistCount = 0;
  let creator = 'Synq';
  let jamStatus = 'unknown'; // 'active' | 'ended' | 'invalid' | 'unknown'
  let jamCode = '';
  let jamMemberCount = 0;
  let jamCurrentTrack = null;

  const apiBaseUrl = process.env.SYNQ_API_BASE_URL || 'https://api.21yash.online/api/v1';

  if (type === 'jam' && id) {
    jamCode = String(id).trim().toUpperCase();
    if (!/^[A-Z0-9]{4}$/.test(jamCode)) {
      jamStatus = 'invalid';
      title = 'Invalid Jam Code';
      artist = 'Jam room codes are 4 alphanumeric characters.';
    } else {
      title = `Jam Room ${jamCode}`;
      try {
        const jamRes = await fetch(`${apiBaseUrl}/jam/${encodeURIComponent(jamCode)}`, {
          headers: { 'Accept': 'application/json' },
          signal: AbortSignal.timeout(3500)
        });
        if (jamRes.ok) {
          const jamJson = await jamRes.json();
          if (jamJson.success && jamJson.data) {
            if (jamJson.data.active) {
              jamStatus = 'active';
              jamMemberCount = Number(jamJson.data.memberCount) || 1;
              artist = `${jamMemberCount} ${jamMemberCount === 1 ? 'listener' : 'listeners'} · Live now`;
              if (jamJson.data.currentTrack && jamJson.data.currentTrack.title) {
                jamCurrentTrack = {
                  title: cleanEntity(jamJson.data.currentTrack.title),
                  artist: cleanEntity(jamJson.data.currentTrack.artist || 'Unknown Artist')
                };
                if (jamJson.data.currentTrack.imageUrl) {
                  imageUrl = upgradeImageUrl(jamJson.data.currentTrack.imageUrl);
                }
              }
            } else {
              jamStatus = 'ended';
              artist = 'This Jam session has ended or expired.';
            }
          }
        }
      } catch {
        // Backend unreachable; fall back cleanly to generic Jam preview
      }
    }
  }

  if (id && type !== 'jam') {
    try {
      if (type === 'playlist') {
        let resolved = false;

        try {
          const beRes = await fetch(`${apiBaseUrl}/music/playlists/preview/${encodeURIComponent(id)}`, {
            headers: { 'Accept': 'application/json' },
            signal: AbortSignal.timeout(3500)
          });
          if (beRes.ok) {
            const beJson = await beRes.json();
            if (beJson.success && beJson.data && (beJson.data.title || (beJson.data.songs && beJson.data.songs.length > 0))) {
              const p = beJson.data;
              title = cleanEntity(p.title || title);
              creator = cleanEntity(p.description ? p.description.replace(/^Curated by\s*/i, '') : 'Synq');
              artist = creator;
              if (p.imageUrl) {
                imageUrl = upgradeImageUrl(p.imageUrl);
              }
              const rawSongs = Array.isArray(p.songs) ? p.songs : [];
              playlistCount = p.songCount || rawSongs.length;
              playlistSongs = rawSongs.map(s => ({
                id: s.id,
                title: cleanEntity(s.title || 'Untitled Track'),
                artist: cleanEntity((s.artists && s.artists[0]?.name) || s.primaryArtists || s.artist || 'Unknown Artist'),
                duration: parseInt(s.duration || s.durationSeconds || '0', 10),
                image: upgradeImageUrl(s.imageUrl || s.image)
              }));
              resolved = true;
            }
          }
        } catch {
          // Backend fetch failed; fall back to JioSaavn
        }

        if (!resolved) {
          const apiUrl = `https://www.jiosaavn.com/api.php?__call=playlist.getDetails&listid=${encodeURIComponent(id)}&_format=json&cc=in&_marker=0`;
          const response = await fetch(apiUrl, {
            headers: { 'User-Agent': 'Mozilla/5.0' },
            signal: AbortSignal.timeout(4000)
          });
          if (response.ok) {
            const data = await response.json();
            if (data && (data.listname || data.title)) {
              title = cleanEntity(data.listname || data.title || title);
              creator = cleanEntity(data.firstname || 'Synq');
              artist = creator;
              if (data.image) {
                imageUrl = upgradeImageUrl(data.image);
              }
              const rawSongs = Array.isArray(data.songs)
                ? data.songs
                : (Array.isArray(data.list) ? data.list : Object.values(data).filter(v => v && typeof v === 'object' && (v.song || v.title)));

              playlistCount = parseInt(data.list_count || rawSongs.length || '0', 10);
              playlistSongs = rawSongs.map(s => ({
                id: s.id,
                title: cleanEntity(s.song || s.title || 'Untitled Track'),
                artist: cleanEntity(s.primary_artists || s.singers || 'Unknown Artist'),
                duration: parseInt(s.duration || '0', 10),
                image: upgradeImageUrl(s.image)
              }));
            }
          }
        }
      } else if (type === 'album') {
        const apiUrl = `https://www.jiosaavn.com/api.php?__call=content.getAlbumDetails&albumid=${encodeURIComponent(id)}&_format=json`;
        const response = await fetch(apiUrl, {
          headers: { 'User-Agent': 'Mozilla/5.0' },
          signal: AbortSignal.timeout(4000)
        });
        if (response.ok) {
          const data = await response.json();
          title = cleanEntity(data.title || data.name || title);
          artist = cleanEntity(data.primary_artists || data.subtitle || 'Various Artists');
          album = title;
          year = data.year || '';
          if (data.image) {
            imageUrl = upgradeImageUrl(data.image);
          }
          const rawSongs = Array.isArray(data.songs) ? data.songs : (Array.isArray(data.list) ? data.list : []);
          playlistCount = rawSongs.length;
          playlistSongs = rawSongs.map(s => ({
            id: s.id,
            title: cleanEntity(s.song || s.title || 'Untitled Track'),
            artist: cleanEntity(s.primary_artists || s.singers || artist),
            duration: parseInt(s.duration || '0', 10),
            image: upgradeImageUrl(s.image)
          }));
        }
      } else if (type === 'artist') {
        const apiUrl = `https://www.jiosaavn.com/api.php?__call=artist.getArtistPageDetails&artistId=${encodeURIComponent(id)}&n_song=20&_format=json`;
        const response = await fetch(apiUrl, {
          headers: { 'User-Agent': 'Mozilla/5.0' },
          signal: AbortSignal.timeout(4000)
        });
        if (response.ok) {
          const data = await response.json();
          title = cleanEntity(data.name || title);
          artist = 'Verified Artist';
          if (data.image) {
            imageUrl = upgradeImageUrl(data.image);
          }
          const rawSongs = (data.topSongs && data.topSongs.songs) ? data.topSongs.songs : (Array.isArray(data.topSongs) ? data.topSongs : []);
          playlistCount = rawSongs.length;
          playlistSongs = rawSongs.map(s => ({
            id: s.id,
            title: cleanEntity(s.song || s.title || 'Untitled Track'),
            artist: cleanEntity(s.primary_artists || s.singers || title),
            duration: parseInt(s.duration || '0', 10),
            image: upgradeImageUrl(s.image)
          }));
        }
      } else {
        const apiUrl = `https://www.jiosaavn.com/api.php?__call=song.getDetails&pids=${encodeURIComponent(id)}&_format=json`;
        const response = await fetch(apiUrl, {
          headers: { 'User-Agent': 'Mozilla/5.0' },
          signal: AbortSignal.timeout(4000)
        });
        if (response.ok) {
          const raw = await response.json();
          const songData = raw[id] || Object.values(raw)[0];
          if (songData) {
            title = cleanEntity(songData.song || songData.title || title);
            artist = cleanEntity(songData.primary_artists || songData.singers || artist);
            album = cleanEntity(songData.album || '');
            year = songData.year || '';
            if (songData.image) {
              imageUrl = upgradeImageUrl(songData.image);
            }
            if (songData.duration) {
              durationSeconds = parseInt(songData.duration, 10) || 0;
            }
          }
        }
      }
    } catch {
      // Fallback cleanly to defaults / query params
    }
  }

  const cleanTitle = escapeHtml(title);
  const cleanArtist = escapeHtml(artist);
  const cleanCreator = escapeHtml(creator);
  const cleanAlbum = escapeHtml(album);
  const cleanYear = escapeHtml(year);
  const cleanImage = escapeHtml(imageUrl === 'https://21yash.online/logo.png' ? '/logo.png' : imageUrl);
  const cleanThumbnail = escapeHtml(getThumbnailUrl(imageUrl));
  const cleanId = encodeURIComponent((type === 'jam' && jamCode ? jamCode : id) || 'sample');

  const domain = '21yash.online';
  const canonicalUrl = `https://${domain}/${type}/${cleanId}`;
  const deepLink = type === 'jam'
    ? (jamCode && jamStatus !== 'invalid' && jamStatus !== 'ended' ? `synq://jam/${cleanId}` : 'synq://jam')
    : `synq://${type}/${cleanId}`;

  const metaDescription = type === 'playlist'
    ? `${playlistCount || playlistSongs.length || 'Curated'} songs · Playlist by ${creator}`
    : type === 'album'
      ? `${artist} · Album (${playlistCount || playlistSongs.length} songs)`
      : type === 'artist'
        ? `Listen to ${title} on Synq · Verified Artist`
        : type === 'jam'
          ? (jamStatus === 'active'
              ? `${jamMemberCount} listening now${jamCurrentTrack ? ` · Playing ${jamCurrentTrack.title}` : ''}`
              : jamStatus === 'ended'
                ? `Jam room ${jamCode} has ended · Start a new Jam on Synq.`
                : jamStatus === 'invalid'
                  ? 'Invalid Jam room code · Enter a 4-character code in Synq.'
                  : `Join Jam room ${jamCode || ''} on Synq for clock-synced group listening.`)
          : `${artist} · ${album || '320kbps AAC'}`;

  const typeLabel = type === 'playlist'
    ? 'PLAYLIST'
    : type === 'artist'
      ? 'ARTIST'
      : type === 'album'
        ? 'ALBUM'
        : type === 'jam'
          ? (jamStatus === 'active' ? 'LIVE JAM ROOM' : (jamStatus === 'ended' ? 'JAM ENDED' : (jamStatus === 'invalid' ? 'INVALID CODE' : 'JAM ROOM')))
          : 'TRACK';

  const subtitleText = type === 'playlist'
    ? `Curated by ${cleanCreator} · ${playlistCount || playlistSongs.length} songs`
    : type === 'album'
      ? `${cleanArtist} · ${cleanYear ? cleanYear + ' · ' : ''}${playlistCount || playlistSongs.length} songs`
      : type === 'artist'
        ? `Verified Artist · ${playlistCount || playlistSongs.length} popular tracks`
        : type === 'jam'
          ? (jamStatus === 'active' || jamStatus === 'ended' || jamStatus === 'invalid' ? cleanArtist : 'Clock-synced shared queue on Android')
          : cleanArtist;

  const ctaLabel = type === 'artist'
    ? 'Open Artist in Synq'
    : type === 'album'
      ? 'Open Album in Synq'
      : type === 'playlist'
        ? 'Open Playlist in Synq'
        : type === 'jam'
          ? (jamStatus === 'ended' || jamStatus === 'invalid' ? 'Open Jam in Synq' : 'Join Jam in Synq')
          : 'Open Track in Synq';

  const html = `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${cleanTitle} | Synq</title>
  <meta name="description" content="${escapeHtml(metaDescription)}">
  <meta name="theme-color" content="#141116">
  <meta name="color-scheme" content="dark">

  <link rel="icon" type="image/svg+xml" href="/favicon.svg?v=3">
  <link rel="alternate icon" type="image/png" href="/logo.png?v=3">

  <meta property="og:site_name" content="Synq">
  <meta property="og:type" content="${type === 'playlist' ? 'music.playlist' : (type === 'album' ? 'music.album' : (type === 'artist' ? 'profile' : 'music.song'))}">
  <meta property="og:title" content="${cleanTitle}">
  <meta property="og:description" content="${escapeHtml(metaDescription)}">
  <meta property="og:image" content="${cleanThumbnail}">
  <meta property="og:image:width" content="250">
  <meta property="og:image:height" content="250">
  <meta property="og:url" content="${canonicalUrl}">

  <meta name="twitter:card" content="summary">
  <meta name="twitter:title" content="${cleanTitle}">
  <meta name="twitter:description" content="${escapeHtml(metaDescription)}">
  <meta name="twitter:image" content="${cleanThumbnail}">

  <link rel="alternate" type="application/json+oembed" href="https://${domain}/api/oembed?type=${type}&id=${cleanId}" title="${cleanTitle}">

  <link rel="preconnect" href="https://fonts.googleapis.com">
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
  <link href="https://fonts.googleapis.com/css2?family=Bricolage+Grotesque:wght@500;600;700&family=DM+Sans:wght@400;500;600&family=JetBrains+Mono:wght@400;500;600&display=swap" rel="stylesheet">
  <link rel="stylesheet" href="/assets/tokens.css">

  <script>
    window.va = window.va || function () { (window.vaq = window.vaq || []).push(arguments); };
  </script>
  <script defer src="/_vercel/insights/script.js"></script>

  <style>
    .share-wrap {
      width: 100%;
      max-width: 640px;
      margin: 0 auto;
      padding: clamp(24px, 4vw, 44px) var(--gutter) 56px;
      display: flex;
      flex-direction: column;
      gap: 18px;
    }

    .share-card {
      background: var(--surface-low);
      border: 1px solid var(--border);
      border-radius: var(--r-lg);
      padding: clamp(18px, 3vw, 28px);
      display: flex;
      flex-direction: column;
      gap: 20px;
      box-shadow: 0 24px 60px rgba(0, 0, 0, 0.48);
    }

    .share-hero {
      display: flex;
      align-items: center;
      gap: 18px;
    }

    .share-art-wrap {
      width: 120px;
      height: 120px;
      flex-shrink: 0;
      border-radius: var(--r-md);
      overflow: hidden;
      background: var(--surface);
      border: 1px solid var(--border);
    }

    .share-art-wrap.is-artist {
      border-radius: 50%;
    }

    .share-art {
      width: 100%;
      height: 100%;
      object-fit: cover;
    }

    .share-art.is-fallback {
      object-fit: contain;
      padding: 18px;
    }

    .share-meta {
      flex: 1;
      min-width: 0;
      display: flex;
      flex-direction: column;
      gap: 6px;
    }

    .type-stamp {
      font-family: var(--font-mono);
      font-size: 11px;
      font-weight: 600;
      letter-spacing: 0.08em;
      color: var(--pink-glow);
      text-transform: uppercase;
    }

    .share-title {
      font-family: var(--font-display);
      font-size: clamp(1.35rem, 3vw, 1.75rem);
      font-weight: 600;
      letter-spacing: -0.025em;
      line-height: 1.18;
      color: var(--ink);
      overflow-wrap: anywhere;
    }

    .share-sub {
      font-size: 14px;
      color: var(--ink-muted);
      overflow-wrap: anywhere;
    }

    .share-tags {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;
      margin-top: 4px;
    }

    .tag-pill {
      font-family: var(--font-mono);
      font-size: 11px;
      padding: 3px 8px;
      border-radius: var(--r-xs);
      background: var(--pink-tint);
      border: 1px solid var(--pink-border);
      color: var(--pink-glow);
    }

    .tag-plain {
      font-size: 12.5px;
      color: var(--ink-dim);
    }

    .preview-strip {
      padding: 12px 14px;
      border-radius: var(--r-md);
      background: var(--surface);
      border: 1px solid var(--border-subtle);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      flex-wrap: wrap;
    }

    .preview-strip-left {
      display: flex;
      align-items: center;
      gap: 10px;
      font-size: 13px;
      color: var(--ink-muted);
    }

    .share-actions {
      display: flex;
      align-items: center;
      gap: 10px;
      flex-wrap: nowrap;
    }

    .share-actions .btn-primary {
      flex: 1 1 auto;
      min-width: 0;
    }

    .share-icon-btn {
      width: 44px;
      min-width: 44px;
      padding: 0;
      flex-shrink: 0;
    }

    .tracklist {
      border-top: 1px solid var(--border-subtle);
      padding-top: 16px;
      display: flex;
      flex-direction: column;
      gap: 4px;
    }

    .tracklist-head {
      display: flex;
      justify-content: space-between;
      padding: 0 10px 8px;
      font-family: var(--font-mono);
      font-size: 11px;
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: var(--ink-dim);
    }

    .track-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      min-height: 48px;
      padding: 8px 10px;
      border-radius: var(--r-sm);
      transition: background-color 0.14s var(--ease);
    }

    .track-row:hover {
      background: var(--surface-high);
    }

    .track-row-left {
      display: flex;
      align-items: center;
      gap: 12px;
      min-width: 0;
      flex: 1;
    }

    .track-num {
      width: 22px;
      font-family: var(--font-mono);
      font-size: 12px;
      color: var(--ink-dim);
      flex-shrink: 0;
      text-align: center;
    }

    .track-thumb {
      width: 40px;
      height: 40px;
      border-radius: var(--r-xs);
      object-fit: cover;
      background: var(--surface);
      border: 1px solid var(--border-subtle);
      flex-shrink: 0;
    }

    .track-thumb.is-fallback {
      object-fit: contain;
      padding: 6px;
    }

    .track-text {
      min-width: 0;
      flex: 1;
    }

    .row-title {
      font-size: 14px;
      font-weight: 600;
      color: var(--ink);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .row-artist {
      font-size: 12.5px;
      color: var(--ink-muted);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .row-dur {
      font-family: var(--font-mono);
      font-size: 12px;
      color: var(--ink-dim);
      flex-shrink: 0;
    }

    .tracklist-items {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }

    .tracklist-items:not(.expanded) .track-row:nth-child(n+11) {
      display: none;
    }

    .tracklist-items.expanded {
      max-height: 440px;
      overflow-y: auto;
      padding-right: 4px;
    }

    .tracklist-items.expanded::-webkit-scrollbar {
      width: 4px;
    }

    .tracklist-items.expanded::-webkit-scrollbar-thumb {
      background: var(--border);
      border-radius: 4px;
    }

    .tracklist-more {
      margin-top: 8px;
      width: 100%;
    }

    @media (max-width: 560px) {
      .share-hero {
        flex-direction: column;
        align-items: flex-start;
      }

      .share-art-wrap {
        width: 96px;
        height: 96px;
      }
    }
  </style>
</head>
<body>
  <a href="#main-content" class="skip-link">Skip to content</a>

  <header class="site-header">
    <div class="wrap">
      <a href="/" class="brand" aria-label="Synq Home">
        <img src="/logo.png" alt="" class="brand-mark" width="30" height="30">
        <span>Syn<span class="brand-accent">q</span></span>
      </a>
      <div class="nav-right">
        <span class="beta-note">Private Android Beta</span>
        <a href="${deepLink}" class="btn btn-primary btn-sm" style="display:inline-flex;">Open App</a>
      </div>
    </div>
  </header>

  <main id="main-content" class="share-wrap">
    <article class="share-card">
      <div class="share-hero">
        <div class="share-art-wrap ${type === 'artist' ? 'is-artist' : ''}">
          <img src="${cleanImage}" alt="${cleanTitle}" class="share-art${cleanImage === '/logo.png' ? ' is-fallback' : ''}" onerror="this.classList.add('is-fallback');this.src='/logo.png'">
        </div>

        <div class="share-meta">
          <div class="type-stamp">${typeLabel}</div>
          <h1 class="share-title">${cleanTitle}</h1>
          <div class="share-sub">${subtitleText}</div>
          <div class="share-tags">
            ${type === 'jam'
              ? `<span class="tag-pill" style="${jamStatus === 'active' ? 'background:var(--green-tint);border-color:var(--green-border);color:var(--green);' : (jamStatus === 'ended' || jamStatus === 'invalid' ? 'background:var(--red-tint);border-color:var(--red-border);color:var(--red);' : '')}">${jamStatus === 'active' ? 'LIVE SESSION' : (jamStatus === 'ended' ? 'ENDED' : (jamStatus === 'invalid' ? 'INVALID' : '320 KBPS AAC'))}</span>`
              : '<span class="tag-pill">320 KBPS AAC</span>'}
            ${cleanAlbum && type !== 'playlist' && type !== 'artist' && type !== 'jam' ? `<span class="tag-plain">${cleanAlbum}${cleanYear ? ' · ' + cleanYear : ''}</span>` : ''}
            ${durationSeconds > 0 ? `<span class="tag-plain tnum">${formatDuration(durationSeconds)}</span>` : ''}
          </div>
        </div>
      </div>

      <div class="preview-strip">
        <div class="preview-strip-left">
          <span class="eyebrow-dot${type === 'jam' && jamStatus === 'active' ? ' green' : ''}"></span>
          <span>${type === 'jam' && jamCurrentTrack
            ? `Now playing: <strong style="color:var(--ink);">${escapeHtml(jamCurrentTrack.title)}</strong> — ${escapeHtml(jamCurrentTrack.artist)}`
            : (type === 'jam' && jamStatus === 'ended'
                ? 'This room is no longer active. Open Synq to start a fresh Jam.'
                : (type === 'jam' && jamStatus === 'invalid'
                    ? 'Check the 4-character invite code and try again in Synq.'
                    : 'Shared link preview · Playback runs natively in Synq for Android.'))}</span>
        </div>
      </div>

      <div class="share-actions">
        <a href="${deepLink}" class="btn btn-primary">${ctaLabel}</a>
        <button type="button" class="btn btn-secondary share-icon-btn" id="share-btn" aria-label="Share" title="Share">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <circle cx="18" cy="5" r="3"></circle>
            <circle cx="6" cy="12" r="3"></circle>
            <circle cx="18" cy="19" r="3"></circle>
            <line x1="8.59" y1="13.51" x2="15.42" y2="17.49"></line>
            <line x1="15.41" y1="6.51" x2="8.59" y2="10.49"></line>
          </svg>
        </button>
      </div>

      ${playlistSongs.length > 0 ? `
      <div class="tracklist">
        <div class="tracklist-head">
          <span>${type === 'artist' ? 'Popular Tracks' : (type === 'album' ? 'Album Tracks' : 'Tracklist')} (${playlistSongs.length})</span>
          <span>Time</span>
        </div>
        <div class="tracklist-items" id="tracklist-items">
          ${playlistSongs.map((song, i) => `
            <a class="track-row" href="${escapeHtml(buildTrackPreviewHref(song))}">
              <div class="track-row-left">
                ${(type === 'artist' || type === 'playlist')
                  ? `<img src="${escapeHtml(song.image || '/logo.png')}" alt="" class="track-thumb${song.image ? '' : ' is-fallback'}" loading="lazy" width="40" height="40" onerror="this.classList.add('is-fallback');this.src='/logo.png'">`
                  : `<span class="track-num">${i + 1}</span>`}
                <div class="track-text">
                  <div class="row-title">${escapeHtml(song.title)}</div>
                  <div class="row-artist">${escapeHtml(song.artist)}</div>
                </div>
              </div>
              <span class="row-dur">${formatDuration(song.duration)}</span>
            </a>
          `).join('')}
        </div>
        ${playlistSongs.length > 10 ? `
          <button type="button" class="btn btn-secondary btn-sm tracklist-more" id="tracklist-more" aria-expanded="false">
            See all ${playlistSongs.length} tracks
          </button>
        ` : ''}
      </div>
      ` : ''}
    </article>
  </main>

  <div id="toast" class="toast" role="status" aria-live="polite"></div>

  <script>
    (function () {
      const canonicalUrl = ${JSON.stringify(canonicalUrl).replace(/</g, '\\u003c').replace(/>/g, '\\u003e')};
      const shareTitle = ${JSON.stringify(title).replace(/</g, '\\u003c').replace(/>/g, '\\u003e')};
      const shareBtn = document.getElementById('share-btn');
      const tracklistItems = document.getElementById('tracklist-items');
      const tracklistMore = document.getElementById('tracklist-more');
      const toast = document.getElementById('toast');
      let toastTimer = null;

      if (tracklistItems && tracklistMore) {
        const totalTracks = tracklistItems.querySelectorAll('.track-row').length;
        tracklistMore.addEventListener('click', () => {
          const expanded = tracklistItems.classList.toggle('expanded');
          tracklistMore.setAttribute('aria-expanded', expanded ? 'true' : 'false');
          tracklistMore.textContent = expanded ? 'Show less' : 'See all ' + totalTracks + ' tracks';
        });
      }

      function showToast(msg) {
        if (!toast) return;
        toast.textContent = msg;
        toast.classList.add('show');
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => toast.classList.remove('show'), 2400);
      }

      if (shareBtn) {
        shareBtn.addEventListener('click', () => {
          if (navigator.share) {
            navigator.share({
              title: shareTitle,
              text: 'Open ' + shareTitle + ' in Synq',
              url: canonicalUrl
            }).catch(() => {});
          } else if (navigator.clipboard) {
            navigator.clipboard.writeText(canonicalUrl)
              .then(() => showToast('Share link copied'))
              .catch(() => showToast('Could not copy link'));
          }
        });
      }
    })();
  </script>
</body>
</html>`;

  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', type === 'jam' ? 'no-store' : 's-maxage=86400, stale-while-revalidate');
  res.status(200).send(html);
}

function cleanEntity(str) {
  if (!str) return '';
  return String(str)
    .replace(/&quot;/g, '"')
    .replace(/&#039;/g, "'")
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>');
}

function escapeHtml(str) {
  if (!str) return '';
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function buildTrackPreviewHref(song) {
  const params = new URLSearchParams();
  if (song.title) params.set('title', song.title);
  if (song.artist) params.set('artist', song.artist);
  if (song.image) params.set('img', song.image);
  if (song.duration > 0) params.set('dur', String(song.duration));
  const base = song.id ? `/track/${encodeURIComponent(song.id)}` : '/track';
  return `${base}?${params.toString()}`;
}

function formatDuration(totalSeconds) {
  if (!totalSeconds || isNaN(totalSeconds)) return '3:45';
  const m = Math.floor(totalSeconds / 60);
  const s = Math.floor(totalSeconds % 60);
  return `${m}:${s < 10 ? '0' : ''}${s}`;
}
