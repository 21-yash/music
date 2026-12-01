import type {
  MusicProvider,
  Song,
  Album,
  Artist,
  ArtistSongsPage,
  ArtistRadioResult,
  Playlist,
  SearchResults,
  StreamInfo,
} from '../providers/music/index';
import { getRedisClient } from '../config/redis';
import { logger } from '../utils/logger';
import { AppError, ServiceUnavailableError } from '../utils/errors';
import { createHash } from 'node:crypto';
import { Types } from 'mongoose';
import { Playlist as PlaylistModel } from '../models/Playlist';
import { User } from '../models/User';
import {
  upgradeImageUrl,
  deduplicateStationSongs,
} from '../providers/music/jiosaavn/jiosaavnMapper';
import { deduplicateRelatedSongs } from '../utils/musicFingerprint';
import { getLyricsWithMeta, LyricsResult } from './lyricsService';

/**
 * Music service — business logic layer.
 *
 * Sits between the controller and the music provider, adding:
 * - Redis caching with appropriate TTLs
 * - Error logging
 * - Provider abstraction (the controller never touches the provider directly)
 *
 * The service holds a reference to a MusicProvider and delegates all
 * data fetching to it. Swapping providers is a single-line change.
 */

// ─── Cache TTLs (seconds) ────────────────────────────────────────────

const CACHE_TTL = {
  search: 5 * 60,       // 5 minutes — search results change often
  song: 30 * 60,        // 30 minutes — song metadata is stable
  album: 15 * 60,       // 15 minutes
  artist: 15 * 60,      // 15 minutes
  artistSongs: 15 * 60, // 15 minutes
  playlist: 15 * 60,    // 15 minutes
  trending: 10 * 60,    // 10 minutes
  related: 30 * 60,     // 30 minutes — station pool & cursor
  artistRadio: 30 * 60, // 30 minutes — artist station pool & cursor
  lyrics: 30 * 24 * 60 * 60, // 30 days (synced)
  lyricsPlain: 7 * 24 * 60 * 60, // 7 days (plain-only)
  lyricsNone: 6 * 60 * 60, // 6 hours (nothing found)
} as const;

// ─── Cache key prefixes ─────────────────────────────────────────────

const CACHE_PREFIX = {
  search: 'music:search:v2:',
  song: 'music:song:',
  album: 'music:album:v2:',
  artist: 'music:artist:v2:',
  artistSongs: 'music:artist_songs:v1:',
  playlist: 'music:playlist:v2:',
  trending: 'music:trending:v2',
  relatedStation: 'music:related:v2:',
  artistRadioStation: 'music:artist_radio:v1:',
  lyrics: 'music:lyrics:v4:',
  streamToken: 'music:stoken:', // maps songId → encrypted streamRef
  streamResolved: 'music:sres:', // maps songId:quality → resolved StreamInfo
} as const;

// ─── Service ─────────────────────────────────────────────────────────

const _providers = new Map<string, MusicProvider>();
let _defaultProviderId = 'jiosaavn';

/**
 * Register a music provider with the service.
 * Call this during app startup for each provider.
 */
export function registerMusicProvider(provider: MusicProvider, isDefault: boolean = false): void {
  _providers.set(provider.id, provider);
  if (isDefault) {
    _defaultProviderId = provider.id;
  }
  logger.info({ provider: provider.id }, 'Music provider registered');
}

export function isProviderRegistered(providerId: string): boolean {
  return _providers.has(providerId);
}

export function getProviderInstance(providerId?: string): MusicProvider | null {
  const id = providerId || _defaultProviderId;
  return _providers.get(id) || null;
}

export function getProvider(providerId?: string): MusicProvider {
  const id = providerId || _defaultProviderId;
  const provider = _providers.get(id);
  if (!provider) {
    throw new Error(`Music provider '${id}' not found or not initialized.`);
  }
  return provider;
}

/**
 * Search for songs, albums, and artists.
 */
export async function search(
  query: string,
  page: number,
  limit: number,
  providerId?: string
): Promise<SearchResults> {
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.search}${hashKey(query)}:${page}:${limit}:${provider.name}`;
  const cached = await getFromCache<SearchResults>(cacheKey);
  if (cached) return cached;

  const results = await provider.search(query, page, limit);

  // Store streamRefs in Redis and strip them from the response
  await storeStreamTokens(results.songs);
  const sanitized = { ...results, songs: results.songs.map(compactSongForList) };

  await setCache(cacheKey, sanitized, CACHE_TTL.search);
  return sanitized;
}

/**
 * Get song details by ID.
 */
export async function getSong(id: string, providerId?: string): Promise<Song | null> {
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.song}${id}:${provider.name}`;
  const cached = await getFromCache<Song>(cacheKey);
  if (cached) return cached;

  const song = await provider.getSong(id);
  if (song) {
    await storeStreamTokens([song]);
    const sanitized = stripStreamRef(song);
    await setCache(cacheKey, sanitized, CACHE_TTL.song);
    return sanitized;
  }
  return song;
}

/**
 * Get album with songs.
 */
export async function getAlbum(id: string, providerId?: string): Promise<Album | null> {
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.album}${id}:${provider.name}`;
  const cached = await getFromCache<Album>(cacheKey);
  if (cached) return cached;

  const album = await provider.getAlbum(id);
  if (album) {
    await storeStreamTokens(album.songs);
    const sanitized = { ...album, songs: album.songs.map(compactSongForList) };
    await setCache(cacheKey, sanitized, CACHE_TTL.album);
    return sanitized;
  }
  return album;
}

/**
 * Get artist with top songs and albums.
 */
export async function getArtist(id: string, providerId?: string): Promise<Artist | null> {
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.artist}${hashKey(id)}:${provider.name}`;
  const cached = await getFromCache<Artist>(cacheKey);
  if (cached) return cached;

  const artist = await provider.getArtist(id);
  if (artist) {
    await storeStreamTokens(artist.topSongs);
    const sanitized = { ...artist, topSongs: artist.topSongs.map(compactSongForList) };
    await setCache(cacheKey, sanitized, CACHE_TTL.artist);
    return sanitized;
  }
  return artist;
}

/**
 * Get paginated songs for an artist profile.
 */
export async function getArtistSongs(
  id: string,
  page: number = 1,
  limit: number = 30,
  providerId?: string,
): Promise<ArtistSongsPage> {
  const provider = getProvider(providerId);
  const safePage = Math.max(1, page);
  const safeLimit = Math.min(Math.max(1, limit), 50);
  const cacheKey = `${CACHE_PREFIX.artistSongs}${hashKey(id)}:${safePage}:${safeLimit}:${provider.name}`;
  const cached = await getFromCache<ArtistSongsPage>(cacheKey);
  if (cached) return cached;

  if (typeof provider.getArtistSongs !== 'function') {
    const artist = await getArtist(id, providerId);
    const songs = artist?.topSongs || [];
    return {
      songs: songs.slice(0, safeLimit),
      total: songs.length,
      page: safePage,
      hasMore: false,
    };
  }

  const pageData = await provider.getArtistSongs(id, safePage, safeLimit);
  await storeStreamTokens(pageData.songs);
  const sanitized: ArtistSongsPage = {
    ...pageData,
    songs: pageData.songs.map(compactSongForList),
  };
  if (sanitized.songs.length > 0) {
    await setCache(cacheKey, sanitized, CACHE_TTL.artistSongs);
  }
  return sanitized;
}

/**
 * Get playlist with songs. Supports both custom user-created playlists (from MongoDB)
 * and external provider playlists (e.g. JioSaavn).
 */
export async function getPlaylist(id: string, providerId?: string): Promise<Playlist | null> {
  // 1. Check if ID is a custom user playlist in MongoDB
  if (Types.ObjectId.isValid(id)) {
    const customCacheKey = `${CACHE_PREFIX.playlist}${id}:custom`;
    const cachedCustom = await getFromCache<Playlist>(customCacheKey);
    if (cachedCustom && (cachedCustom.title || (cachedCustom.songs && cachedCustom.songs.length > 0))) {
      return cachedCustom;
    }

    try {
      const customPlaylist = await PlaylistModel.findById(id).lean();
      if (customPlaylist) {
        let creatorName = 'Synq User';
        try {
          const user = await User.findById(customPlaylist.userId, 'username').lean();
          if (user?.username) {
            creatorName = user.username;
          }
        } catch {}

        const mappedSongs: Song[] = (customPlaylist.songs || []).map((s) => ({
          id: s.songId,
          title: s.title,
          artists: [{ id: '', name: s.artist, imageUrl: null }],
          album: null,
          duration: s.duration || 0,
          imageUrl: upgradeImageUrl(s.imageUrl),
          year: '',
          language: '',
          hasLyrics: false,
          playCount: 0,
          label: '',
          streamRef: s.songId,
          providerId: s.providerId || 'jiosaavn',
        }));

        await storeStreamTokens(mappedSongs);

        const customResult: Playlist = {
          id: customPlaylist._id.toString(),
          title: customPlaylist.name,
          description: customPlaylist.description || `Curated by ${creatorName}`,
          imageUrl: upgradeImageUrl(
            customPlaylist.imageUrl || (mappedSongs.length > 0 ? mappedSongs[0].imageUrl : null),
          ),
          songCount: mappedSongs.length,
          followerCount: 0,
          songs: mappedSongs.map(stripStreamRef),
          providerId: 'custom',
        };

        // Cache custom playlist with 5 minute TTL
        await setCache(customCacheKey, customResult, 5 * 60);
        return customResult;
      }
    } catch (err) {
      logger.error({ err, id }, 'Failed to fetch custom playlist from MongoDB');
    }
  }

  // 2. Fallback to external provider (e.g. JioSaavn)
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.playlist}${id}:${provider.name}`;
  const cached = await getFromCache<Playlist>(cacheKey);
  // Only accept cached value if it is non-empty
  if (cached && (cached.title || (cached.songs && cached.songs.length > 0))) {
    return cached;
  }

  const playlist = await provider.getPlaylist(id);
  if (playlist && (playlist.title || (playlist.songs && playlist.songs.length > 0))) {
    await storeStreamTokens(playlist.songs);
    const sanitized = { ...playlist, songs: playlist.songs.map(compactSongForList) };
    await setCache(cacheKey, sanitized, CACHE_TTL.playlist);
    return sanitized;
  }
  return playlist;
}

function hasHomeContent(data: import('../providers/music/types').HomeData): boolean {
  return (
    data.featuredReleases.length > 0 ||
    data.topPlaylists.length > 0 ||
    data.charts.length > 0 ||
    data.bestOf.length > 0
  );
}

/**
 * Get trending songs.
 */
export async function getTrending(providerId?: string): Promise<Song[]> {
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.trending}:${provider.name}`;
  const cached = await getFromCache<Song[]>(cacheKey);
  if (cached && cached.length > 0) return cached;

  const songs = await provider.getTrending();
  if (songs.length === 0) {
    throw new ServiceUnavailableError('Music service is temporarily unavailable');
  }
  await storeStreamTokens(songs);
  const sanitized = songs.map(compactSongForList);
  await setCache(cacheKey, sanitized, CACHE_TTL.trending);
  return sanitized;
}

/**
 * Get homepage data.
 */
export async function getHomeData(providerId?: string): Promise<import('../providers/music/types').HomeData> {
  const provider = getProvider(providerId);
  const cacheKey = `music:home:${provider.name}`;
  const cached = await getFromCache<import('../providers/music/types').HomeData>(cacheKey);
  if (cached && hasHomeContent(cached)) return cached;

  const homeData = await provider.getHomeData();
  if (!hasHomeContent(homeData)) {
    throw new ServiceUnavailableError('Music service is temporarily unavailable');
  }
  await setCache(cacheKey, homeData, CACHE_TTL.trending);
  return homeData;
}

export interface RelatedSongsOptions {
  limit?: number;
  excludeIds?: string[];
  userId?: string;
}

interface RelatedStationState {
  stationId: string | null;
  pool: Song[];
  servedIds: string[];
  seedLanguage?: string;
}

interface ArtistRadioState {
  stationId: string | null;
  artistName: string;
  pool: Song[];
  servedIds: string[];
  blendedMode: boolean;
  similarArtists: Array<{ id: string; name: string }>;
  similarIndex: number;
  catalogFallbacked?: boolean;
}

function shuffleTopTierWindow(songs: Song[], windowSize: number): Song[] {
  if (songs.length <= 1) return songs;
  const w = Math.min(songs.length, Math.max(1, windowSize));
  const copy = [...songs];
  for (let i = w - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

const stationLocks = new Map<string, Promise<unknown>>();

async function runStationExclusive<T>(key: string, fn: () => Promise<T>): Promise<T> {
  const prev = stationLocks.get(key) ?? Promise.resolve();
  let release!: () => void;
  const current = new Promise<void>((res) => {
    release = res;
  });
  const chain = prev.catch(() => {}).then(() => current);
  stationLocks.set(key, chain);
  try {
    await prev.catch(() => {});
    return await fn();
  } finally {
    release();
    if (stationLocks.get(key) === chain) {
      stationLocks.delete(key);
    }
  }
}

/**
 * Get related/recommended songs for a given track.
 * Uses stateful provider radio stations (webradio) cached in Redis so repeat plays
 * advance through fresh tracks while preserving station relevance order
 * (only shuffling within the top tier, never re-ranking by play count).
 */
export async function getRelatedSongs(
  songId: string,
  providerId?: string,
  seedTitle?: string,
  seedArtist?: string,
  options: RelatedSongsOptions = {},
): Promise<Song[]> {
  const provider = getProvider(providerId);
  const limit = Math.min(Math.max(1, options.limit ?? 10), 30);
  const scope = options.userId ? hashKey(options.userId) : 'global';
  const stationKey = `${CACHE_PREFIX.relatedStation}${scope}:${songId}:${provider.name}`;

  return runStationExclusive(stationKey, async () => {
    let state = await getFromCache<RelatedStationState>(stationKey);
    if (!state) {
      state = { stationId: null, pool: [], servedIds: [] };
    }

    // Resolve seed language once if needed for language-consistent station filtering
    if (!state.seedLanguage) {
      try {
        const seedSong = await getSong(songId, providerId);
        if (seedSong?.language) {
          state.seedLanguage = seedSong.language;
        }
      } catch {
        // Non-fatal
      }
    }

    const excludedIds = new Set<string>([
      songId,
      ...(options.excludeIds || []),
      ...state.servedIds,
    ]);

    let unusedPool = deduplicateStationSongs(state.pool, {
      seedTitle,
      seedArtist,
      seedLanguage: state.seedLanguage,
      excludedIds,
      shuffleTopTier: false,
    });

    // Top up from stateful radio station if pool is low
    if (
      unusedPool.length < limit &&
      typeof provider.createSongRadioStation === 'function' &&
      typeof provider.getRadioStationSongs === 'function'
    ) {
      if (!state.stationId) {
        state.stationId = await provider.createSongRadioStation([songId]);
      }
      if (state.stationId) {
        const batch = await provider.getRadioStationSongs(
          state.stationId,
          Math.max(limit * 2, 20),
        );
        if (batch.length > 0) {
          await storeStreamTokens(batch);
          unusedPool = deduplicateStationSongs([...unusedPool, ...batch], {
            seedTitle,
            seedArtist,
            seedLanguage: state.seedLanguage,
            excludedIds,
            shuffleTopTier: false,
          });
        }
      }
    }

    // If pool is still short (e.g. YouTube provider or webradio exhausted/unavailable)
    if (unusedPool.length < limit) {
      let fallback: Song[] = [];
      if (typeof provider.getRelatedSongs === 'function') {
        fallback = await provider.getRelatedSongs(songId);
      }
      if (fallback.length === 0 && seedArtist) {
        try {
          const searchRes = await provider.search(seedArtist, 1, 15);
          fallback = searchRes.songs;
        } catch {
          fallback = [];
        }
      }
      if (fallback.length > 0) {
        await storeStreamTokens(fallback);
        const dedupedFallback = deduplicateRelatedSongs(
          fallback,
          seedTitle,
          seedArtist,
          new Set([...excludedIds, ...unusedPool.map((s) => s.id)]),
          (s) => s.id,
        );
        unusedPool = [...unusedPool, ...dedupedFallback];
      }
    }

    // If user played past everything we served before in this 30m window, allow recycling remaining station songs
    if (unusedPool.length === 0 && state.servedIds.length > 0) {
      state.servedIds = [];
      if (
        typeof provider.createSongRadioStation === 'function' &&
        typeof provider.getRadioStationSongs === 'function'
      ) {
        state.stationId = await provider.createSongRadioStation([songId]);
        if (state.stationId) {
          const freshBatch = await provider.getRadioStationSongs(
            state.stationId,
            Math.max(limit * 2, 20),
          );
          if (freshBatch.length > 0) {
            await storeStreamTokens(freshBatch);
            unusedPool = deduplicateStationSongs(freshBatch, {
              seedTitle,
              seedArtist,
              seedLanguage: state.seedLanguage,
              excludedIds: new Set([songId, ...(options.excludeIds || [])]),
              shuffleTopTier: false,
            });
          }
        }
      }
    }

    // Shuffle only within the top tier so station relevance order is respected
    const topShuffled = shuffleTopTierWindow(
      unusedPool,
      Math.min(unusedPool.length, Math.max(limit + 4, 14)),
    );
    const selected = topShuffled.slice(0, limit);
    const selectedIds = new Set(selected.map((s) => s.id));
    const remaining = topShuffled.slice(limit).filter((s) => !selectedIds.has(s.id));

    await storeStreamTokens(selected);

    state.pool = remaining.map(compactSongForList);
    state.servedIds = [...state.servedIds, ...selected.map((s) => s.id)].slice(-120);
    await setCache(stationKey, state, CACHE_TTL.related);

    return selected.map(compactSongForList);
  });
}

export interface ArtistRadioOptions {
  artistName?: string;
  limit?: number;
  excludeIds?: string[];
  userId?: string;
  providerId?: string;
}

/**
 * Get Artist Radio tracks using JioSaavn artist station + catalog fallback,
 * blending similar artists once the artist's own catalog is exhausted.
 */
export async function getArtistRadio(
  artistId: string,
  options: ArtistRadioOptions = {},
): Promise<ArtistRadioResult> {
  const provider = getProvider(options.providerId);
  const limit = Math.min(Math.max(1, options.limit ?? 20), 40);
  const scope = options.userId ? hashKey(options.userId) : 'global';
  const stationKey = `${CACHE_PREFIX.artistRadioStation}${scope}:${hashKey(artistId)}:${provider.name}`;

  return runStationExclusive(stationKey, async () => {
    let state = await getFromCache<ArtistRadioState>(stationKey);
    if (!state) {
      state = {
        stationId: null,
        artistName: options.artistName?.trim() || '',
        pool: [],
        servedIds: [],
        blendedMode: false,
        similarArtists: [],
        similarIndex: 0,
      };
    }

    if (!state.artistName) {
      const artist = await getArtist(artistId, options.providerId);
      if (artist?.name) {
        state.artistName = artist.name;
      }
    }

    let excludedIds = new Set<string>([
      ...(options.excludeIds || []),
      ...state.servedIds,
    ]);

    let pool = deduplicateStationSongs(state.pool, {
      excludedIds,
      shuffleTopTier: false,
    });

    const fillFromOwnAndSimilar = async () => {
      // 1. Primary artist station batches (only while not yet in blended mode)
      if (
        !state!.blendedMode &&
        pool.length < limit &&
        state!.artistName &&
        typeof provider.createArtistRadioStation === 'function' &&
        typeof provider.getRadioStationSongs === 'function'
      ) {
        if (!state!.stationId) {
          state!.stationId = await provider.createArtistRadioStation(state!.artistName);
        }

        if (state!.stationId) {
          const batch = await provider.getRadioStationSongs(
            state!.stationId,
            Math.max(limit, 20),
          );
          if (batch.length > 0) {
            await storeStreamTokens(batch);
            pool = deduplicateStationSongs([...pool, ...batch], {
              excludedIds,
              shuffleTopTier: false,
            });
          }
        }
      }

      // 2. Supplement from artist's own topSongs + page 2 before blending similar artists
      if (!state!.blendedMode && pool.length < limit && !state!.catalogFallbacked) {
        state!.catalogFallbacked = true;
        try {
          const artist = await provider.getArtist(artistId);
          const extraSongs: Song[] = [...(artist?.topSongs || [])];
          if (typeof provider.getArtistSongs === 'function') {
            const page2 = await provider.getArtistSongs(artistId, 2, 40);
            extraSongs.push(...page2.songs);
          }
          if (extraSongs.length > 0) {
            await storeStreamTokens(extraSongs);
            pool = deduplicateStationSongs([...pool, ...extraSongs], {
              excludedIds,
              shuffleTopTier: false,
            });
          }
        } catch {
          // Non-fatal
        }
      }

      // 3. If artist's own catalog is exhausted, blend similar artists AFTER own songs
      let blended = false;
      const ownCount = pool.length;
      if (pool.length < limit) {
        state!.blendedMode = true;
        blended = true;

        if (
          state!.similarArtists.length === 0 &&
          typeof provider.getSimilarArtists === 'function'
        ) {
          state!.similarArtists = await provider.getSimilarArtists(artistId);
        }

        while (pool.length < limit && state!.similarIndex < state!.similarArtists.length) {
          const sim = state!.similarArtists[state!.similarIndex];
          state!.similarIndex += 1;
          try {
            let simSongs: Song[] = [];
            if (
              typeof provider.createArtistRadioStation === 'function' &&
              typeof provider.getRadioStationSongs === 'function'
            ) {
              const simStation = await provider.createArtistRadioStation(sim.name);
              if (simStation) {
                simSongs = await provider.getRadioStationSongs(simStation, 15);
              }
            }
            if (simSongs.length === 0) {
              const simArtist = await provider.getArtist(sim.id);
              simSongs = simArtist?.topSongs || [];
            }
            if (simSongs.length > 0) {
              await storeStreamTokens(simSongs);
              pool = deduplicateStationSongs([...pool, ...simSongs], {
                excludedIds,
                shuffleTopTier: false,
              });
            }
          } catch {
            // Skip failing similar artist
          }
        }

        // If artist had no similarArtists metadata (e.g. smaller indie artist), seed song radio from top track
        if (
          pool.length < limit &&
          typeof provider.createSongRadioStation === 'function' &&
          typeof provider.getRadioStationSongs === 'function'
        ) {
          try {
            const seedTrackId = state!.servedIds[0] || (await provider.getArtist(artistId))?.topSongs?.[0]?.id;
            if (seedTrackId) {
              const songStation = await provider.createSongRadioStation([seedTrackId]);
              if (songStation) {
                const radioSongs = await provider.getRadioStationSongs(songStation, 20);
                if (radioSongs.length > 0) {
                  await storeStreamTokens(radioSongs);
                  pool = deduplicateStationSongs([...pool, ...radioSongs], {
                    excludedIds,
                    shuffleTopTier: false,
                  });
                }
              }
            }
          } catch {
            // Non-fatal
          }
        }
      }

      return { blended, ownCount };
    };

    let { blended: blendedNow, ownCount: ownSongsCount } = await fillFromOwnAndSimilar();

    // If all tracks were exhausted within this 30m Redis window, recycle servedIds and restart cleanly
    if (pool.length === 0 && state.servedIds.length > 0) {
      state.servedIds = [];
      state.blendedMode = false;
      state.similarIndex = 0;
      state.catalogFallbacked = false;
      state.stationId = null;
      excludedIds = new Set<string>(options.excludeIds || []);
      const refilled = await fillFromOwnAndSimilar();
      blendedNow = refilled.blended;
      ownSongsCount = refilled.ownCount;
    }

    // Shuffle own tracks among themselves, and blended similar-artist tracks among themselves,
    // so the requested artist's own tracks always play before blended similar-artist tracks.
    let orderedForBatch: Song[];
    if (blendedNow && ownSongsCount > 0 && ownSongsCount < pool.length) {
      const ownPart = shuffleTopTierWindow(pool.slice(0, ownSongsCount), ownSongsCount);
      const blendedPart = shuffleTopTierWindow(
        pool.slice(ownSongsCount),
        Math.max(1, limit - ownSongsCount + 4),
      );
      orderedForBatch = [...ownPart, ...blendedPart];
    } else {
      orderedForBatch = shuffleTopTierWindow(
        pool,
        Math.min(pool.length, Math.max(limit + 4, 15)),
      );
    }

    const selected = orderedForBatch.slice(0, limit);
    const selectedIds = new Set(selected.map((s) => s.id));
    const remaining = orderedForBatch.slice(limit).filter((s) => !selectedIds.has(s.id));

    await storeStreamTokens(selected);

    state.pool = remaining.map(compactSongForList);
    state.servedIds = [...state.servedIds, ...selected.map((s) => s.id)].slice(-200);
    await setCache(stationKey, state, CACHE_TTL.artistRadio);

    return {
      songs: selected.map(compactSongForList),
      blendedSimilarArtists: blendedNow && selected.length > 0,
    };
  });
}

const inflightLyrics = new Map<string, Promise<LyricsResult>>();

/**
 * Get synchronized or plain lyrics for a track.
 */
export async function getLyrics(
  title: string,
  artist: string,
  duration?: number,
  songId?: string,
  providerId?: string
): Promise<LyricsResult> {
  const durSuffix = duration && duration > 0 ? `_${Math.round(duration)}` : '';
  const cacheKey = `${CACHE_PREFIX.lyrics}${hashKey(`${title}_${artist}${durSuffix}`)}`;
  const cached = await getFromCache<LyricsResult>(cacheKey);
  if (cached) return cached;

  const pending = inflightLyrics.get(cacheKey); // coalesce identical in-flight requests
  if (pending) return pending;

  const task = (async () => {
    let provider: MusicProvider | undefined;
    try { provider = getProvider(providerId); } catch { provider = undefined; }
    const p = provider;
    const fallbackGetter = (p && typeof p.getLyrics === 'function' && songId)
      ? () => p.getLyrics!(songId)
      : undefined;

    const { result, cacheable } = await getLyricsWithMeta(title, artist, duration, fallbackGetter);

    if (cacheable) {
      const ttl = result.isSynced ? CACHE_TTL.lyrics
        : result.source === 'none' ? CACHE_TTL.lyricsNone
        : CACHE_TTL.lyricsPlain;
      await setCache(cacheKey, result, ttl);
    }
    return result;
  })().finally(() => inflightLyrics.delete(cacheKey));

  inflightLyrics.set(cacheKey, task);
  return task;
}

/**
 * Resolve a stream URL from a song ID.
 *
 * Looks up the stored streamRef for the given song ID from Redis,
 * then delegates to the provider to decrypt/resolve the actual CDN URL.
 * This ensures the encrypted media URL never leaves the server.
 *
 * Not cached — stream URLs may be time-limited.
 */
export async function resolveStreamUrl(
  songId: string,
  quality: 'high' | 'medium' | 'low' = 'high',
  providerId?: string
): Promise<StreamInfo> {
  const provider = getProvider(providerId);
  const cacheKey = `${CACHE_PREFIX.streamResolved}${songId}:${quality}:${provider.name}`;
  const cached = await getFromCache<StreamInfo>(cacheKey);
  if (cached) return cached;

  // Look up the stored streamRef for this song ID
  let streamRef = await getStreamToken(songId);

  if (!streamRef) {
    // If not in Redis (expired/evicted), fetch fresh from provider with 1 retry
    let song: Song | null = null;
    let lastError: unknown = null;

    for (let attempt = 1; attempt <= 2; attempt++) {
      try {
        song = await provider.getSong(songId);
        if (song && song.streamRef) {
          break;
        }
      } catch (err) {
        lastError = err;
      }

      if (attempt === 1) {
        const errorMsg = lastError instanceof Error ? lastError.message : (song ? 'No streamRef in song' : 'Song not found');
        logger.warn(
          { songId, provider: provider.name, attempt: 1, error: errorMsg },
          'resolveStreamUrl token missing, retrying provider.getSong after 300ms'
        );
        await new Promise((resolve) => setTimeout(resolve, 300));
      }
    }

    if (!song || !song.streamRef) {
      const errorMsg = lastError instanceof Error ? lastError.message : (song ? 'No streamRef in song' : 'Song not found');
      logger.warn(
        { songId, provider: provider.name, attempt: 2, error: errorMsg },
        'resolveStreamUrl failed after retry'
      );
      throw new AppError('Stream unavailable for this song', 404, 'STREAM_UNAVAILABLE');
    }

    await storeStreamTokens([song]);
    streamRef = song.streamRef;
  }

  try {
    const result = await provider.resolveStreamUrl(streamRef, quality);
    // Cache the resolved result for 2 hours (CDN links are usually valid for 4-6 hours)
    await setCache(cacheKey, result, 2 * 60 * 60);
    return result;
  } catch (err) {
    if (err instanceof AppError) throw err;
    throw new AppError('Stream unavailable for this song', 404, 'STREAM_UNAVAILABLE');
  }
}

// ─── Redis cache helpers ─────────────────────────────────────────────

/**
 * Hash a string for use in cache keys.
 * Prevents cache key injection and keeps keys a consistent length.
 */
function hashKey(input: string): string {
  return createHash('sha256').update(input).digest('hex').slice(0, 16);
}

async function getFromCache<T>(key: string): Promise<T | null> {
  try {
    const redis = getRedisClient();
    const data = await redis.get(key);
    if (!data) return null;
    return JSON.parse(data) as T;
  } catch {
    // Cache failures are non-fatal — fall through to provider
    return null;
  }
}

async function setCache(key: string, data: unknown, ttl: number): Promise<void> {
  try {
    const redis = getRedisClient();
    await redis.setex(key, ttl, JSON.stringify(data));
  } catch {
    // Cache write failures are non-fatal
  }
}

// ─── Stream token helpers ────────────────────────────────────────────

/** TTL for stream tokens — 2 hours (generous, covers long listening sessions). */
const STREAM_TOKEN_TTL = 2 * 60 * 60;

/**
 * Strip the streamRef from a song before sending to the client.
 * The client uses the song ID to request streams, not the raw encrypted URL.
 */
function stripStreamRef(song: Song): Song {
  return {
    ...song,
    album: song.album ? { id: song.album.id, title: song.album.title, imageUrl: null } : null,
    streamRef: '',
  };
}

/**
 * Compact song payload for list endpoints (search, related, artist tracks, radio, playlists).
 * Drops duplicate album.imageUrl and unused nested artist imageUrls to reduce wire & Redis size.
 */
function compactSongForList(song: Song): Song {
  return {
    ...song,
    artists: (song.artists || []).slice(0, 4).map((a) => ({
      id: a.id,
      name: a.name,
      imageUrl: null,
    })),
    album: song.album
      ? { id: song.album.id, title: song.album.title, imageUrl: null }
      : null,
    streamRef: '',
  };
}

/**
 * Store songId → streamRef mappings in Redis.
 * These are used by resolveStreamUrl to look up the encrypted URL server-side.
 */
export async function storeStreamTokens(songs: Song[]): Promise<void> {
  try {
    const redis = getRedisClient();
    const pipeline = redis.pipeline();
    for (const song of songs) {
      if (song.streamRef) {
        pipeline.setex(`${CACHE_PREFIX.streamToken}${song.id}`, STREAM_TOKEN_TTL, song.streamRef);
      }
    }
    await pipeline.exec();
  } catch {
    // Non-fatal — resolveStreamUrl has a fallback to fetch fresh from provider
  }
}

/**
 * Store stream token for a single song.
 * For YouTube songs without streamRef, defaults streamRef to song.id.
 */
export async function storeStreamTokensFor(song: Song): Promise<void> {
  const streamRef = song.streamRef || (song.providerId === 'youtube' ? song.id : '');
  if (!streamRef) return;
  await storeStreamTokens([{ ...song, streamRef }]);
}

/**
 * Retrieve the stored streamRef for a song ID.
 */
export async function getStreamToken(songId: string): Promise<string | null> {
  try {
    const redis = getRedisClient();
    return await redis.get(`${CACHE_PREFIX.streamToken}${songId}`);
  } catch {
    return null;
  }
}
