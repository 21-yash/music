import { describe, it, expect, vi, beforeEach } from 'vitest';
import request from 'supertest';
import { createApp } from '../../src/app';
import { jam2Manager } from '../../src/jam2/manager';
import { Room } from '../../src/jam2/types';

vi.mock('../../src/jam2/manager', () => ({
  jam2Manager: {
    getRoom: vi.fn(),
  },
}));

function makeActiveRoom(overrides: Partial<Room> = {}): Room {
  const now = Date.now();
  return {
    code: 'K7M2',
    version: 3,
    hostUserId: 'secret-host-id',
    createdAt: now,
    members: new Map([
      [
        'secret-host-id',
        {
          userId: 'secret-host-id',
          username: 'PrivateHostName',
          joinedAt: now,
          online: true,
          lastSeenAt: now,
          perms: { queueAdd: true, playback: true, queueManage: true },
        },
      ],
      [
        'secret-guest-id',
        {
          userId: 'secret-guest-id',
          username: 'PrivateGuestName',
          joinedAt: now,
          online: true,
          lastSeenAt: now,
          perms: { queueAdd: true, playback: false, queueManage: false },
        },
      ],
    ]),
    defaults: { queueAdd: true, playback: false, queueManage: false },
    queue: [],
    history: [],
    nowPlaying: {
      item: {
        qid: 'q1',
        addedByUserId: 'secret-host-id',
        addedAt: now,
        recommended: false,
        song: {
          id: 'song-1',
          title: 'Kesariya',
          artists: [
            { id: 'a1', name: 'Arijit Singh' },
            { id: 'a2', name: 'Pritam' },
          ],
          duration: 268,
          imageUrl: 'https://example.com/art.jpg',
          year: '2022',
          language: 'hindi',
          hasLyrics: true,
          playCount: 0,
          label: '',
          streamRef: '',
          providerId: 'jiosaavn',
        },
      },
      status: 'playing',
      positionMs: 12000,
      anchorServerTs: now,
      trackSeq: 1,
    },
    ...overrides,
  };
}

describe('GET /api/v1/jam/:code (public preview)', () => {
  const app = createApp();

  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('returns safe public metadata for an active 4-char Jam room without leaking private user data', async () => {
    vi.mocked(jam2Manager.getRoom).mockResolvedValue(makeActiveRoom());

    const res = await request(app).get('/api/v1/jam/k7m2');

    expect(res.status).toBe(200);
    expect(jam2Manager.getRoom).toHaveBeenCalledWith('K7M2');
    expect(res.body).toEqual({
      success: true,
      data: {
        active: true,
        code: 'K7M2',
        memberCount: 2,
        currentTrack: {
          title: 'Kesariya',
          artist: 'Arijit Singh, Pritam',
          imageUrl: 'https://example.com/art.jpg',
        },
      },
      message: null,
    });

    const raw = JSON.stringify(res.body);
    expect(raw).not.toContain('secret-host-id');
    expect(raw).not.toContain('PrivateHostName');
    expect(raw).not.toContain('PrivateGuestName');
  });

  it('supports /api/v1/jam/preview/:code and handles rooms with no active track', async () => {
    vi.mocked(jam2Manager.getRoom).mockResolvedValue(
      makeActiveRoom({
        nowPlaying: {
          item: null,
          status: 'idle',
          positionMs: 0,
          anchorServerTs: Date.now(),
          trackSeq: 0,
        },
      }),
    );

    const res = await request(app).get('/api/v1/jam/preview/K7M2');

    expect(res.status).toBe(200);
    expect(res.body.data).toEqual({
      active: true,
      code: 'K7M2',
      memberCount: 2,
      currentTrack: null,
    });
  });

  it('returns active: false for a valid 4-char room that does not exist or expired', async () => {
    vi.mocked(jam2Manager.getRoom).mockResolvedValue(null);

    const res = await request(app).get('/api/v1/jam/ABCD');

    expect(res.status).toBe(200);
    expect(res.body.data).toEqual({
      active: false,
      code: 'ABCD',
      memberCount: 0,
      currentTrack: null,
    });
  });

  it('rejects invalid room codes with 422 VALIDATION_ERROR', async () => {
    const res = await request(app).get('/api/v1/jam/794-201');

    expect(res.status).toBe(422);
    expect(res.body.success).toBe(false);
    expect(res.body.error.code).toBe('VALIDATION_ERROR');
    expect(jam2Manager.getRoom).not.toHaveBeenCalled();
  });
});
