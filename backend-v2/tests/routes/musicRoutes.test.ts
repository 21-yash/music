import { describe, it, expect, vi, beforeEach } from 'vitest';
import request from 'supertest';
import { createApp } from '../../src/app';
import * as musicService from '../../src/services/musicService';

vi.mock('../../src/middleware/apiKey', () => ({
  requireApiKey: (_req: any, _res: any, next: any) => next(),
}));

vi.mock('../../src/middleware/authenticate', () => ({
  authenticate: (req: any, _res: any, next: any) => {
    req.user = { userId: 'user-test-1', username: 'yash' };
    next();
  },
}));

vi.mock('../../src/services/musicService', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/services/musicService')>();
  return {
    ...actual,
    getRelatedSongs: vi.fn(),
    getArtistSongs: vi.fn(),
    getArtistRadio: vi.fn(),
  };
});

describe('Music Routes — /related, /artists/:id/songs, /artists/:id/radio', () => {
  const app = createApp();

  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('validates and forwards limit, excludeIds, and userId on GET /api/v1/music/related', async () => {
    vi.mocked(musicService.getRelatedSongs).mockResolvedValue([]);

    const res = await request(app).get(
      '/api/v1/music/related?songId=abc123&limit=12&excludeIds=x1,x2',
    );

    expect(res.status).toBe(200);
    expect(musicService.getRelatedSongs).toHaveBeenCalledWith(
      'abc123',
      undefined,
      undefined,
      undefined,
      {
        limit: 12,
        excludeIds: ['x1', 'x2'],
        userId: 'user-test-1',
      },
    );
  });

  it('returns 422 on GET /api/v1/music/related without songId/id', async () => {
    const res = await request(app).get('/api/v1/music/related?limit=10');
    expect(res.status).toBe(422);
  });

  it('returns paginated artist songs on GET /api/v1/music/artists/:id/songs', async () => {
    vi.mocked(musicService.getArtistSongs).mockResolvedValue({
      songs: [],
      total: 100,
      page: 2,
      hasMore: true,
    });

    const res = await request(app).get('/api/v1/music/artists/459320/songs?page=2&limit=30');
    expect(res.status).toBe(200);
    expect(res.body.data).toEqual({
      songs: [],
      total: 100,
      page: 2,
      hasMore: true,
    });
    expect(musicService.getArtistSongs).toHaveBeenCalledWith('459320', 2, 30, undefined);
  });

  it('returns artist radio songs and blend flag on GET /api/v1/music/artists/:id/radio', async () => {
    vi.mocked(musicService.getArtistRadio).mockResolvedValue({
      songs: [],
      blendedSimilarArtists: true,
    });

    const res = await request(app).get(
      '/api/v1/music/artists/1350398/radio?name=The%20Local%20Train&limit=20&excludeIds=s1,s2',
    );
    expect(res.status).toBe(200);
    expect(res.body.data).toEqual({
      songs: [],
      blendedSimilarArtists: true,
    });
    expect(musicService.getArtistRadio).toHaveBeenCalledWith('1350398', {
      artistName: 'The Local Train',
      limit: 20,
      excludeIds: ['s1', 's2'],
      userId: 'user-test-1',
      providerId: undefined,
    });
  });
});
