import { describe, it, expect, vi, beforeEach } from 'vitest';
import request from 'supertest';
import { createApp } from '../../src/app';
import * as musicService from '../../src/services/musicService';

vi.mock('../../src/services/musicService', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/services/musicService')>();
  return {
    ...actual,
    getPlaylist: vi.fn(),
  };
});

describe('GET /api/v1/music/playlists/preview/:id', () => {
  const app = createApp();

  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('returns public playlist metadata without requiring auth or API key', async () => {
    vi.mocked(musicService.getPlaylist).mockResolvedValue({
      id: '65f0a1b2c3d4e5f6a7b8c9d0',
      title: 'Late Night Drives',
      description: 'Curated by Yash',
      imageUrl: 'https://example.com/cover.jpg',
      songCount: 1,
      followerCount: 0,
      providerId: 'custom',
      songs: [
        {
          id: 'song-1',
          title: 'Kesariya',
          artists: [{ id: '', name: 'Arijit Singh', imageUrl: null }],
          album: null,
          duration: 268,
          imageUrl: 'https://example.com/song.jpg',
          year: '',
          language: '',
          hasLyrics: false,
          playCount: 0,
          label: '',
          streamRef: 'secret-token',
          providerId: 'jiosaavn',
        },
      ],
    });

    const res = await request(app).get('/api/v1/music/playlists/preview/65f0a1b2c3d4e5f6a7b8c9d0');

    expect(res.status).toBe(200);
    expect(res.body.success).toBe(true);
    expect(res.body.data).toEqual({
      id: '65f0a1b2c3d4e5f6a7b8c9d0',
      title: 'Late Night Drives',
      description: 'Curated by Yash',
      imageUrl: 'https://example.com/cover.jpg',
      songCount: 1,
      songs: [
        {
          id: 'song-1',
          title: 'Kesariya',
          artists: [{ id: '', name: 'Arijit Singh', imageUrl: null }],
          duration: 268,
          imageUrl: 'https://example.com/song.jpg',
        },
      ],
    });
    expect(JSON.stringify(res.body)).not.toContain('secret-token');
  });

  it('returns 404 when playlist does not exist', async () => {
    vi.mocked(musicService.getPlaylist).mockResolvedValue(null);

    const res = await request(app).get('/api/v1/music/playlists/preview/65f0a1b2c3d4e5f6a7b8c9d0');
    expect(res.status).toBe(404);
  });

  it('keeps /api/v1/music/playlists/:id protected without API key/auth', async () => {
    const res = await request(app).get('/api/v1/music/playlists/65f0a1b2c3d4e5f6a7b8c9d0');
    expect([401, 403]).toContain(res.status);
  });
});
