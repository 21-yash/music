import { describe, it, expect, vi, beforeEach } from 'vitest';
import type { MusicProvider } from '../../src/providers/music/MusicProvider';
import type { Song, Artist } from '../../src/providers/music/types';

const redisStore = new Map<string, string>();

vi.mock('../../src/config/redis', () => ({
  getRedisClient: () => ({
    get: vi.fn(async (key: string) => redisStore.get(key) ?? null),
    setex: vi.fn(async (key: string, _ttl: number, val: string) => {
      redisStore.set(key, val);
      return 'OK';
    }),
    pipeline: () => {
      const ops: Array<() => void> = [];
      return {
        setex: (key: string, _ttl: number, val: string) => {
          ops.push(() => redisStore.set(key, val));
        },
        exec: async () => {
          ops.forEach((op) => op());
          return [];
        },
      };
    },
  }),
}));

import * as musicService from '../../src/services/musicService';

function makeSong(id: string, title: string, artistName = 'Arijit Singh', playCount = 1000): Song {
  return {
    id,
    title,
    artists: [{ id: 'art-1', name: artistName, imageUrl: 'https://c.saavncdn.com/artists/a.jpg' }],
    album: { id: 'alb-1', title: 'Album', imageUrl: 'https://c.saavncdn.com/alb.jpg' },
    duration: 240,
    imageUrl: 'https://c.saavncdn.com/song.jpg',
    year: '2024',
    language: 'hindi',
    hasLyrics: true,
    playCount,
    label: 'T-Series',
    streamRef: `enc-${id}`,
    providerId: 'test-saavn',
  };
}

describe('musicService — related stations, artist catalog & artist radio', () => {
  let batchCallCount = 0;

  const mockProvider: MusicProvider = {
    name: 'TestSaavn',
    id: 'test-saavn',
    search: vi.fn(async () => ({ songs: [], albums: [], artists: [], totalSongs: 0, query: '' })),
    getSong: vi.fn(async (id: string) => makeSong(id, 'Seed Song')),
    getSongsByIds: vi.fn(async () => []),
    getAlbum: vi.fn(async () => null),
    getArtist: vi.fn(async (id: string): Promise<Artist | null> => {
      if (id === 'sim-1') {
        return {
          id: 'sim-1',
          name: 'Similar Artist',
          imageUrl: null,
          bio: '',
          followerCount: 100,
          topSongs: [makeSong('sim-s1', 'Sim Track 1', 'Similar Artist'), makeSong('sim-s2', 'Sim Track 2', 'Similar Artist')],
          albums: [],
          providerId: 'test-saavn',
        };
      }
      return {
        id,
        name: 'The Local Train',
        imageUrl: null,
        bio: '',
        followerCount: 500,
        topSongs: [makeSong('own-1', 'Choo Lo', 'The Local Train')],
        albums: Array.from({ length: 15 }, (_, i) => ({ id: `al-${i}`, title: `Album ${i}`, imageUrl: null })),
        providerId: 'test-saavn',
        totalSongs: 26,
        hasMoreSongs: false,
      };
    }),
    getArtistSongs: vi.fn(async (_id: string, page: number) => ({
      songs: page === 2 ? [makeSong('own-2', 'Aaoge Tum Kabhi', 'The Local Train')] : [],
      total: 2,
      page,
      hasMore: false,
    })),
    getSimilarArtists: vi.fn(async () => [{ id: 'sim-1', name: 'Similar Artist' }]),
    getPlaylist: vi.fn(async () => null),
    getTrending: vi.fn(async () => []),
    getHomeData: vi.fn(async () => ({
      featuredReleases: [],
      topPlaylists: [],
      charts: [],
      bestOf: [],
      popularArtists: [],
    })),
    createSongRadioStation: vi.fn(async () => 'song-station-1'),
    createArtistRadioStation: vi.fn(async (name: string) =>
      name === 'Similar Artist' ? 'sim-station-1' : 'artist-station-1',
    ),
    getRadioStationSongs: vi.fn(async (stationId: string) => {
      if (stationId === 'song-station-1') {
        batchCallCount += 1;
        if (batchCallCount === 1) {
          return Array.from({ length: 12 }, (_, i) =>
            makeSong(`rel-${i + 1}`, `Related Track ${i + 1}`, 'Artist', 1000 - i),
          );
        }
        return Array.from({ length: 12 }, (_, i) =>
          makeSong(`rel-b2-${i + 1}`, `Related Batch2 ${i + 1}`, 'Artist', 500 - i),
        );
      }
      if (stationId === 'artist-station-1') {
        return [makeSong('own-1', 'Choo Lo', 'The Local Train')];
      }
      return [
        makeSong('sim-s3', 'Sim Station Track 1', 'Similar Artist'),
        makeSong('sim-s4', 'Sim Station Track 2', 'Similar Artist'),
      ];
    }),
    resolveStreamUrl: vi.fn(async () => ({ type: 'none', message: 'unused' })),
  };

  beforeEach(() => {
    redisStore.clear();
    batchCallCount = 0;
    vi.clearAllMocks();
    musicService.registerMusicProvider(mockProvider, true);
  });

  it('serves non-repeating batches across repeat related calls and compacts list payloads', async () => {
    const first = await musicService.getRelatedSongs(
      'seed-1',
      'test-saavn',
      'Seed Song',
      'Arijit Singh',
      { limit: 6, userId: 'user-1' },
    );
    expect(first).toHaveLength(6);
    expect(first[0].streamRef).toBe('');
    expect(first[0].album?.imageUrl).toBeNull();
    expect(first[0].artists[0]?.imageUrl).toBeNull();

    const second = await musicService.getRelatedSongs(
      'seed-1',
      'test-saavn',
      'Seed Song',
      'Arijit Singh',
      { limit: 6, userId: 'user-1' },
    );
    expect(second).toHaveLength(6);

    const firstIds = new Set(first.map((s) => s.id));
    for (const song of second) {
      expect(firstIds.has(song.id)).toBe(false);
    }
  });

  it('honors excludeIds passed by client or Jam room', async () => {
    const res = await musicService.getRelatedSongs(
      'seed-1',
      'test-saavn',
      'Seed Song',
      'Arijit Singh',
      { limit: 5, excludeIds: ['rel-1', 'rel-2', 'rel-3'], userId: 'user-2' },
    );

    const returnedIds = new Set(res.map((s) => s.id));
    expect(returnedIds.has('rel-1')).toBe(false);
    expect(returnedIds.has('rel-2')).toBe(false);
    expect(returnedIds.has('rel-3')).toBe(false);
  });

  it('blends similar artists and sets blendedSimilarArtists=true when artist catalog is smaller than limit', async () => {
    const radio = await musicService.getArtistRadio('1350398', {
      artistName: 'The Local Train',
      limit: 4,
      userId: 'user-3',
      providerId: 'test-saavn',
    });

    expect(radio.blendedSimilarArtists).toBe(true);
    expect(radio.songs.length).toBeGreaterThanOrEqual(3);
    expect(radio.songs.some((s) => s.id === 'own-1')).toBe(true);
    expect(radio.songs.some((s) => s.artists[0]?.name === 'Similar Artist')).toBe(true);
    expect(radio.songs[0].streamRef).toBe('');
  });

  it('serializes concurrent getRelatedSongs calls without losing served track state', async () => {
    const [a, b] = await Promise.all([
      musicService.getRelatedSongs('seed-1', 'test-saavn', 'Seed Song', 'Arijit Singh', {
        limit: 5,
        userId: 'user-concurrent',
      }),
      musicService.getRelatedSongs('seed-1', 'test-saavn', 'Seed Song', 'Arijit Singh', {
        limit: 5,
        userId: 'user-concurrent',
      }),
    ]);

    expect(a).toHaveLength(5);
    expect(b).toHaveLength(5);
    const aIds = new Set(a.map((s) => s.id));
    for (const s of b) {
      expect(aIds.has(s.id)).toBe(false);
    }
  });
});
