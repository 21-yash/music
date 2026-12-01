import type { Song, ArtistCredit, AlbumRef } from '../types';
import type { JioSaavnRawSong } from './jiosaavnTypes';
import { getBaseSongTitle } from '../../../utils/musicFingerprint';

/**
 * Maps raw JioSaavn API data to normalized app types.
 *
 * Responsibilities:
 * - Clean HTML entities from text fields
 * - Extract artist credits from the various JioSaavn response formats
 * - Upgrade image URLs to high resolution
 * - Store encrypted_media_url as the opaque streamRef
 */

const PROVIDER_ID = 'jiosaavn';

// ─── Text cleanup ────────────────────────────────────────────────────

const HTML_ENTITIES: Record<string, string> = {
  '&amp;': '&',
  '&lt;': '<',
  '&gt;': '>',
  '&quot;': '"',
  '&#039;': "'",
  '&apos;': "'",
};

const ENTITY_REGEX = /&(?:amp|lt|gt|quot|#039|apos);/g;

export function cleanText(text: string | undefined | null): string {
  if (!text) return '';
  return text.replace(ENTITY_REGEX, (match) => HTML_ENTITIES[match] ?? match);
}

// ─── Image URL ───────────────────────────────────────────────────────

/**
 * Upgrade JioSaavn image to highest quality (500x500).
 * Handles all JioSaavn CDN formats:
 * - https://c.saavncdn.com/...-150x150.jpg -> -500x500.jpg
 * - https://c.saavncdn.com/..._150x150.jpg -> _500x500.jpg
 * - https://c.saavncdn.com/.../150x150.jpg -> /500x500.jpg
 * Also handles 50x50, 150x150, 250x250, 350x350, and upgrades http to https.
 */
export function upgradeImageUrl(url: string | undefined | null): string | null {
  if (!url) return null;
  let upgraded = url
    .replace(/([-_/])(?:50x50|150x150|250x250|350x350)\b/gi, '$1500x500')
    .replace(/\b(?:50x50|150x150|250x250|350x350)\b/gi, '500x500');
  if (upgraded.startsWith('http://')) {
    upgraded = 'https://' + upgraded.slice(7);
  }
  return upgraded;
}

// ─── Artist extraction ──────────────────────────────────────────────

/**
 * Extract artist credits from the various formats JioSaavn uses.
 *
 * Priority: artistMap.primary_artists > primary_artists string > singers > music
 */
export function extractArtists(raw: any): ArtistCredit[] {
  // Case 1: Structured artist data (array in artistMap.primary_artists or artistMap.artists)
  const artistArray = raw.artistMap?.primary_artists || raw.artistMap?.artists;
  if (Array.isArray(artistArray) && artistArray.length > 0) {
    return artistArray.map((a: any) => ({
      id: String(a.id || ''),
      name: cleanText(a.name),
      imageUrl: upgradeImageUrl(a.image),
    }));
  }

  // Case 2: artistMap as a dictionary { [artistName]: artistId }
  if (raw.artistMap && typeof raw.artistMap === 'object' && !Array.isArray(raw.artistMap)) {
    const entries = Object.entries(raw.artistMap).filter(
      ([, v]) => typeof v === 'string' || typeof v === 'number'
    );
    if (entries.length > 0) {
      return entries.map(([name, id]) => ({
        id: String(id),
        name: cleanText(name),
        imageUrl: null,
      }));
    }
  }

  // Case 3: Comma-separated strings with primary_artists_id
  const artistNames = cleanText(raw.primary_artists || raw.singers || raw.music || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

  const artistIds = String(raw.primary_artists_id || raw.music_id || '')
    .split(',')
    .map((s: string) => s.trim())
    .filter(Boolean);

  if (artistNames.length > 0) {
    return artistNames.map((name, index) => ({
      id: artistIds[index] || '',
      name,
      imageUrl: null,
    }));
  }

  return [];
}

// ─── Album extraction ───────────────────────────────────────────────

export function extractAlbumRef(raw: JioSaavnRawSong): AlbumRef | null {
  if (!raw.album && !raw.albumid) return null;

  const albumTitle =
    typeof raw.album === 'string'
      ? raw.album
      : raw.album?.name ?? '';

  const albumId =
    raw.albumid ??
    (typeof raw.album === 'object' ? raw.album?.id : '') ??
    '';

  if (!albumTitle && !albumId) return null;

  return {
    id: albumId,
    title: cleanText(albumTitle),
    imageUrl: upgradeImageUrl(raw.image), // Song image is typically the album art
  };
}

// ─── Song mapping ───────────────────────────────────────────────────

/**
 * Normalize api_version=4 payloads where media/album/artist fields live under `more_info`.
 */
export function normalizeRawSong(raw: JioSaavnRawSong): JioSaavnRawSong {
  if (!raw || !raw.more_info) return raw;
  const m = raw.more_info;
  return {
    ...raw,
    encrypted_media_url: raw.encrypted_media_url || m.encrypted_media_url,
    media_preview_url: raw.media_preview_url || m.media_preview_url,
    duration: raw.duration ?? m.duration,
    album: raw.album ?? m.album,
    albumid: raw.albumid ?? m.album_id,
    label: raw.label ?? m.label,
    has_lyrics: raw.has_lyrics ?? m.has_lyrics,
    artistMap: raw.artistMap ?? m.artistMap,
    music: raw.music ?? m.music,
    primary_artists: raw.primary_artists ?? m.primary_artists,
    singers: raw.singers ?? m.singers,
    release_date: raw.release_date ?? m.release_date,
  };
}

/**
 * Map a raw JioSaavn song object to a normalized Song.
 *
 * Returns null if the song has no playable media URL.
 */
export function mapSong(rawInput: JioSaavnRawSong): Song | null {
  if (!rawInput) return null;
  const raw = normalizeRawSong(rawInput);

  // Must have a media URL to be playable
  if (!raw.encrypted_media_url && !raw.media_preview_url) return null;

  const title = cleanText(raw.song || raw.title || raw.name || '');
  if (!title) return null;

  return {
    id: raw.id,
    title,
    artists: extractArtists(raw).slice(0, 4),
    album: extractAlbumRef(raw),
    duration: parseInt(String(raw.duration || '0'), 10) || 0,
    imageUrl: upgradeImageUrl(raw.image),
    year:
      raw.year || (raw.release_date ? raw.release_date.split('-')[0] : '') || '',
    language: raw.language || '',
    hasLyrics: raw.has_lyrics === 'true' || raw.has_lyrics === true,
    playCount: parseInt(String(raw.play_count || '0'), 10) || 0,
    label: cleanText(raw.label),
    streamRef: raw.encrypted_media_url || raw.media_preview_url || '',
    providerId: PROVIDER_ID,
  };
}

// ─── Deduplication & scoring ────────────────────────────────────────

/**
 * Patterns indicating a non-original variant that should be ranked lower.
 */
const VARIANT_PATTERNS = [
  /\b(karaoke|instrumental|cover|remix|lofi|lo-fi|reverb|slowed)\b/i,
  /\b(8d\s*audio|reverb\s*\+\s*slowed|bass\s*boosted)\b/i,
  /\b(unplugged|acoustic\s*version|live\s*version)\b/i,
  /\b(reprise|revisited|recreated|remastered)\b/i,
  /\blofi\s*mix\b/i,
  /\bslowed\s*\+\s*reverb\b/i,
];

/**
 * Generate a fingerprint for deduplication.
 *
 * Normalizes the title by:
 * - Lowercasing
 * - Removing parenthetical suffixes like "(From ...)" or "(Official Video)"
 * - Removing all non-alphanumeric characters
 * - Using the first artist name only (covers often have different artists)
 *
 * Two songs with the same fingerprint are considered duplicates.
 */
function unicodeBaseTitle(title: string): string {
  const asciiBase = getBaseSongTitle(title);
  if (asciiBase) return asciiBase;

  // Preserve non-Latin scripts (Devanagari, Gurmukhi, Tamil, CJK, etc.)
  return cleanText(title)
    .toLowerCase()
    .replace(/\s*[\(\[\{].*?[\)\]\}]/g, '')
    .replace(/[^\p{L}\p{M}\p{N}\s]/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function unicodeSongFingerprint(
  title: string,
  primaryArtist?: string,
  fallbackId?: string,
): string {
  const baseTitle = unicodeBaseTitle(title);
  if (!baseTitle) {
    return fallbackId ? `id:${fallbackId}` : '';
  }
  const baseArtist = (primaryArtist || '')
    .toLowerCase()
    .replace(/[^\p{L}\p{M}\p{N}\s]/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .split(' ')[0] || '';
  return `${baseTitle}__${baseArtist}`;
}

export function songFingerprint(song: Song): string {
  const title = unicodeBaseTitle(song.title) || `id:${song.id}`;

  // Use first artist for fingerprint (ignore featured artists)
  const artist = (song.artists[0]?.name || '')
    .toLowerCase()
    .replace(/[^\p{L}\p{M}\p{N}]/gu, '');

  // Round duration to nearest 5 seconds to handle rounding differences
  // between autocomplete and search results for the same song
  const safeDuration = Number.isFinite(song.duration) ? song.duration : 0;
  const roundedDuration = Math.round(safeDuration / 5) * 5;

  return `${title}|${artist}|${roundedDuration}`;
}

/**
 * Score a song for ranking.
 *
 * Higher score = should appear first.
 *
 * Factors:
 * - Play count (log scale — a 10M play count song scores much higher than 10K)
 * - Whether the artist has an ID (indicates a known/verified artist)
 * - Whether the title matches a variant pattern (penalized)
 * - Song has album info (original releases usually do)
 * - Has lyrics
 */
export function scoreSong(song: Song): number {
  let score = 0;

  // Play count: log10 scale, capped contribution
  // 1M plays → 6, 100K → 5, 10K → 4, 1K → 3
  if (song.playCount > 0) {
    score += Math.min(Math.log10(song.playCount), 10);
  }

  // Artist with a real ID (from artistMap) — likely a known artist
  if (song.artists[0]?.id) {
    score += 2;
  }

  // Has album info — original releases almost always have this
  if (song.album?.id) {
    score += 1;
  }

  // Has lyrics
  if (song.hasLyrics) {
    score += 0.5;
  }

  // Variant penalty — covers, karaoke, remixes rank lower
  const isVariant = VARIANT_PATTERNS.some((p) => p.test(song.title));
  if (isVariant) {
    score -= 5;
  }

  return score;
}

/**
 * Deduplicate and rank a list of songs.
 *
 * For each group of duplicates (same fingerprint), keeps the one with
 * the highest score. Then sorts the final list by score descending.
 */
export function deduplicateAndRank(songs: Song[]): Song[] {
  const seen = new Map<string, { song: Song; score: number }>();

  for (const song of songs) {
    const fp = songFingerprint(song);
    const sc = scoreSong(song);

    const existing = seen.get(fp);
    if (!existing || sc > existing.score) {
      seen.set(fp, { song, score: sc });
    }
  }

  return Array.from(seen.values())
    .sort((a, b) => b.score - a.score)
    .map((entry) => entry.song);
}

export function isVariantTitle(title: string): boolean {
  return VARIANT_PATTERNS.some((p) => p.test(title));
}

export interface StationDedupOptions {
  seedTitle?: string;
  seedArtist?: string;
  seedLanguage?: string;
  excludedIds?: Set<string>;
  topTierWindow?: number;
  shuffleTopTier?: boolean;
}

/**
 * Deduplicate radio/station tracks while preserving the station's relevance order.
 * Does NOT re-rank by play count so JioSaavn webradio mood/vibe ordering stays intact.
 * Optionally shuffles only within the top-tier window for fresh replay variety.
 */
export function deduplicateStationSongs(
  songs: Song[],
  options: StationDedupOptions = {},
): Song[] {
  const {
    seedTitle,
    seedArtist,
    seedLanguage,
    excludedIds,
    topTierWindow = 12,
    shuffleTopTier = false,
  } = options;

  const seenFingerprints = new Set<string>();
  const seenIds = new Set<string>(excludedIds ?? []);

  if (seedTitle) {
    const seedFp = unicodeSongFingerprint(seedTitle, seedArtist);
    if (seedFp) seenFingerprints.add(seedFp);
  }

  const sameLang: Song[] = [];
  const otherLang: Song[] = [];
  const variantFallback: Song[] = [];
  const targetLang = seedLanguage?.trim().toLowerCase() || '';

  for (const song of songs) {
    if (!song?.id || seenIds.has(song.id)) continue;

    const fp = unicodeSongFingerprint(song.title, song.artists[0]?.name, song.id);
    if (!fp || seenFingerprints.has(fp)) continue;

    // Never let an earlier remix/cover/lofi variant block the original version appearing later
    if (isVariantTitle(song.title)) {
      seenIds.add(song.id);
      variantFallback.push(song);
      continue;
    }

    seenIds.add(song.id);
    seenFingerprints.add(fp);

    const songLang = song.language?.trim().toLowerCase() || '';
    if (targetLang && songLang && songLang !== targetLang) {
      otherLang.push(song);
    } else {
      sameLang.push(song);
    }
  }

  let ordered: Song[];
  if (sameLang.length > 0 || otherLang.length > 0) {
    ordered = [...sameLang, ...otherLang];
  } else {
    ordered = [];
    for (const v of variantFallback) {
      const fp = unicodeSongFingerprint(v.title, v.artists[0]?.name, v.id);
      if (!fp || seenFingerprints.has(fp)) continue;
      seenFingerprints.add(fp);
      ordered.push(v);
    }
  }

  if (!shuffleTopTier || ordered.length <= 1) {
    return ordered;
  }

  const windowSize = Math.min(ordered.length, Math.max(1, topTierWindow));
  const topTier = ordered.slice(0, windowSize);
  for (let i = topTier.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [topTier[i], topTier[j]] = [topTier[j], topTier[i]];
  }
  return [...topTier, ...ordered.slice(windowSize)];
}
