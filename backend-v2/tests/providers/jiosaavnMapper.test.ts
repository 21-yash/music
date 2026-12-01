import { describe, it, expect } from 'vitest';
import {
  mapSong,
  upgradeImageUrl,
  deduplicateStationSongs,
} from '../../src/providers/music/jiosaavn/jiosaavnMapper';
import type { JioSaavnRawSong } from '../../src/providers/music/jiosaavn/jiosaavnTypes';
import type { Song } from '../../src/providers/music/types';

function makeSong(overrides: Partial<Song> = {}): Song {
  return {
    id: 'id-1',
    title: 'Sample Song',
    artists: [{ id: 'a1', name: 'Artist One', imageUrl: null }],
    album: { id: 'al1', title: 'Album', imageUrl: null },
    duration: 210,
    imageUrl: 'https://c.saavncdn.com/123/test-500x500.jpg',
    year: '2024',
    language: 'hindi',
    hasLyrics: false,
    playCount: 1000,
    label: 'Label',
    streamRef: 'enc',
    providerId: 'jiosaavn',
    ...overrides,
  };
}

describe('JioSaavn Mapper & Station Deduplication', () => {
  it('unwraps api_version=4 more_info fields and upgrades .webp image URLs', () => {
    const raw: JioSaavnRawSong = {
      id: 'qZtKBMZ_',
      title: 'Apna Bana Le',
      image: 'https://c.saavncdn.com/815/Bhediya-Hindi-2023-150x150.webp',
      language: 'hindi',
      year: '2023',
      play_count: 240381587,
      more_info: {
        album_id: '38682222',
        album: 'Bhediya',
        label: 'Zee Music Co.',
        encrypted_media_url: 'ENCRYPTED_REF_123',
        duration: '261',
        has_lyrics: 'false',
        artistMap: {
          primary_artists: [
            {
              id: '461968',
              name: 'Sachin-Jigar',
              image: 'https://c.saavncdn.com/artists/Sachin_Jigar_150x150.jpg',
            },
            {
              id: '459320',
              name: 'Arijit Singh',
              image: 'https://c.saavncdn.com/artists/Arijit_Singh_150x150.jpg',
            },
          ],
        },
      },
    };

    const mapped = mapSong(raw);
    expect(mapped).not.toBeNull();
    expect(mapped!.id).toBe('qZtKBMZ_');
    expect(mapped!.title).toBe('Apna Bana Le');
    expect(mapped!.duration).toBe(261);
    expect(mapped!.streamRef).toBe('ENCRYPTED_REF_123');
    expect(mapped!.album?.id).toBe('38682222');
    expect(mapped!.album?.title).toBe('Bhediya');
    expect(mapped!.artists.map((a) => a.name)).toEqual(['Sachin-Jigar', 'Arijit Singh']);
    expect(mapped!.imageUrl).toBe(
      'https://c.saavncdn.com/815/Bhediya-Hindi-2023-500x500.webp',
    );
  });

  it('upgrades http and 50x50/150x150 URLs to https 500x500', () => {
    expect(upgradeImageUrl('http://c.saavncdn.com/1/art-150x150.jpg')).toBe(
      'https://c.saavncdn.com/1/art-500x500.jpg',
    );
  });

  it('preserves station order without re-ranking by playCount and filters variants', () => {
    const lowPlayRelevant = makeSong({ id: 's1', title: 'Ik Mulaqaat', playCount: 500 });
    const remixNoise = makeSong({ id: 's2', title: 'Ambarsariya - Remix', playCount: 99999999 });
    const highPlaySecond = makeSong({ id: 's3', title: 'Ambarsariya', playCount: 9000000 });
    const duplicateFirst = makeSong({ id: 's4', title: 'Ik Mulaqaat (From "Dream Girl")', playCount: 8000000 });
    const wrongLang = makeSong({ id: 's5', title: 'Random English', language: 'english', playCount: 50000000 });
    const thirdHindi = makeSong({ id: 's6', title: 'Sawaar Loon', playCount: 100 });

    const deduped = deduplicateStationSongs(
      [lowPlayRelevant, remixNoise, highPlaySecond, duplicateFirst, wrongLang, thirdHindi],
      {
        seedTitle: 'Isq Risk',
        seedArtist: 'Sohail Sen',
        seedLanguage: 'hindi',
        excludedIds: new Set(['seed-1']),
        shuffleTopTier: false,
      },
    );

    // Keeps station order: s1 (lowPlay) stays BEFORE s3 (highPlay), s2/s4 dropped, s5 moved after Hindi songs
    expect(deduped.map((s) => s.id)).toEqual(['s1', 's3', 's6', 's5']);
  });

  it('keeps distinct non-Latin (Devanagari/Unicode) titles separate and handles NaN duration', () => {
    const dev1 = makeSong({ id: 'd1', title: 'तुम ही हो', artists: [{ id: 'a1', name: 'अरिजीत सिंह', imageUrl: null }] });
    const dev2 = makeSong({ id: 'd2', title: 'अपना बना ले', artists: [{ id: 'a1', name: 'अरिजीत सिंह', imageUrl: null }] });
    const deduped = deduplicateStationSongs([dev1, dev2], { shuffleTopTier: false });
    expect(deduped.map((s) => s.id)).toEqual(['d1', 'd2']);

    const badDuration = mapSong({
      id: 'bad-dur',
      title: 'Test Song',
      duration: 'invalid-nan',
      encrypted_media_url: 'enc123',
    });
    expect(badDuration?.duration).toBe(0);
  });
});
