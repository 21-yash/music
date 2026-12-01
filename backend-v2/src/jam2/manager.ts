import { randomInt } from 'crypto';
import { Server } from 'socket.io';
import { logger } from '../utils/logger';
import { getRelatedSongs } from '../services/musicService';
import { getRedisClient } from '../config/redis';
import { jam2Store, Jam2Store } from './store';
import { applyCommand } from './reducer';
import { checkCommandPermission } from './permissions';
import {
  Room,
  RoomSnapshot,
  serializeRoom,
  getExpectedPosition,
  ClientCommand,
  Jam2Event,
  Jam2Error,
  Jam2ErrorCode,
  JAM_ROOM_CODE_CHARS,
  DEFAULT_ROOM_PERMS,
  Song,
  Jam2Tick,
  MAX_ROOM_MEMBERS,
} from './types';

export function runSafely(label: string, fn: () => void | Promise<void>): void {
  try {
    const res = fn();
    if (res && typeof (res as Promise<void>).catch === 'function') {
      (res as Promise<void>).catch((err) => {
        logger.error({ err, label }, 'Unhandled async error in Jam2 task');
      });
    }
  } catch (err) {
    logger.error({ err, label }, 'Unhandled sync error in Jam2 task');
  }
}

export class KeyedMutex {
  private chains = new Map<string, Promise<unknown>>();

  async runExclusive<T>(key: string, fn: () => Promise<T>): Promise<T> {
    const normalizedKey = key.trim().toUpperCase();
    const prev = this.chains.get(normalizedKey) ?? Promise.resolve();

    let release: () => void;
    const current = new Promise<void>((resolve) => {
      release = resolve;
    });

    const chainPromise = prev.catch(() => {}).then(() => current);
    this.chains.set(normalizedKey, chainPromise);

    try {
      await prev.catch(() => {});
      return await fn();
    } finally {
      release!();
      if (this.chains.get(normalizedKey) === chainPromise) {
        this.chains.delete(normalizedKey);
      }
    }
  }
}

export type RelatedSongsFetcher = (
  songId: string,
  providerId?: string,
  seedTitle?: string,
  seedArtist?: string,
  options?: { limit?: number; excludeIds?: string[]; userId?: string },
) => Promise<Song[]>;

interface SocketMetadata {
  code: string;
  userId: string;
  username: string;
}

export class Jam2Manager {
  private io: Server | null = null;
  private store: Jam2Store;
  private fetchRelatedSongs: RelatedSongsFetcher;
  private mutex = new KeyedMutex();

  // Socket tracking
  private socketMeta = new Map<string, SocketMetadata>();
  private roomUserSockets = new Map<string, Map<string, Set<string>>>();
  private userActiveRoom = new Map<string, string>(); // userId -> active roomCode (Task B11: O(1) room lookup)

  // Timers
  private trackFallbackTimers = new Map<string, NodeJS.Timeout>();
  private hostGraceTimers = new Map<string, NodeJS.Timeout>();
  private inflightRecs = new Set<string>();
  private recsSeededForTrackSeq = new Map<string, number>();
  private kickedUsers = new Map<string, Map<string, number>>();
  private loggedZeroDuration = new Set<string>();
  private lastTTLRefresh = new Map<string, number>();
  private recsFailedAt = new Map<string, number>();

  // Background interval timers
  private pruneInterval: NodeJS.Timeout | null = null;
  private heartbeatInterval: NodeJS.Timeout | null = null;

  // Rate limiting timestamp windows
  private cmdRateLimits = new Map<string, number[]>();
  private createRateLimits = new Map<string, number[]>();
  private joinFailRateLimits = new Map<string, number[]>();
  private timeRateLimits = new Map<string, number[]>();

  constructor(
    store: Jam2Store = jam2Store,
    fetcher: RelatedSongsFetcher = getRelatedSongs,
  ) {
    this.store = store;
    this.fetchRelatedSongs = fetcher;
    this.startBackgroundJobs();
  }

  setIO(io: Server): void {
    this.io = io;
  }

  // ─── Rate Limiting ───────────────────────────────────────────────────

  checkCmdRateLimit(key: string, max = 20, windowMs = 10000): boolean {
    const now = Date.now();
    const timestamps = (this.cmdRateLimits.get(key) || []).filter(
      (ts) => now - ts < windowMs,
    );
    if (timestamps.length >= max) {
      this.cmdRateLimits.set(key, timestamps);
      return false;
    }
    timestamps.push(now);
    this.cmdRateLimits.set(key, timestamps);
    return true;
  }

  checkCreateRateLimit(userId: string, max = 5, windowMs = 60000): boolean {
    const now = Date.now();
    const timestamps = (this.createRateLimits.get(userId) || []).filter(
      (ts) => now - ts < windowMs,
    );
    if (timestamps.length >= max) {
      this.createRateLimits.set(userId, timestamps);
      return false;
    }
    timestamps.push(now);
    this.createRateLimits.set(userId, timestamps);
    return true;
  }

  clearCreateRateLimits(): void {
    this.createRateLimits.clear();
  }

  getActiveRoomForUser(userId: string): string | null {
    return this.userActiveRoom.get(userId) || null;
  }

  getUserSockets(code: string, userId: string): string[] {
    const normalizedCode = code.toUpperCase();
    const set = this.roomUserSockets.get(normalizedCode)?.get(userId);
    return set ? Array.from(set) : [];
  }

  checkJoinFailRateLimit(userId: string, max = 5, windowMs = 60000): boolean {
    const now = Date.now();
    const timestamps = (this.joinFailRateLimits.get(userId) || []).filter(
      (ts) => now - ts < windowMs,
    );
    if (timestamps.length >= max) {
      this.joinFailRateLimits.set(userId, timestamps);
      return false;
    }
    return true;
  }

  recordJoinFailure(userId: string, windowMs = 60000): void {
    const now = Date.now();
    const timestamps = (this.joinFailRateLimits.get(userId) || []).filter(
      (ts) => now - ts < windowMs,
    );
    timestamps.push(now);
    this.joinFailRateLimits.set(userId, timestamps);
  }

  checkTimeRateLimit(key: string, max = 30, windowMs = 60000): boolean {
    const now = Date.now();
    const timestamps = (this.timeRateLimits.get(key) || []).filter(
      (ts) => now - ts < windowMs,
    );
    if (timestamps.length >= max) {
      this.timeRateLimits.set(key, timestamps);
      return false;
    }
    timestamps.push(now);
    this.timeRateLimits.set(key, timestamps);
    return true;
  }

  // ─── Room Code Generation (Task B11: async only, strict JAM_ROOM_CODE_CHARS) ────

  async generateUniqueRoomCode(): Promise<string> {
    for (let attempt = 0; attempt < 150; attempt++) {
      let code = '';
      for (let i = 0; i < 4; i++) {
        code += JAM_ROOM_CODE_CHARS[randomInt(0, JAM_ROOM_CODE_CHARS.length)];
      }
      const exists = await this.store.checkRoomExists(code);
      if (!exists) {
        return code;
      }
    }
    // Fallback: guaranteed unique 4-character code check loop using only JAM_ROOM_CODE_CHARS
    for (let attempt = 0; attempt < 50; attempt++) {
      let fallbackCode = '';
      for (let i = 0; i < 4; i++) {
        fallbackCode += JAM_ROOM_CODE_CHARS[randomInt(0, JAM_ROOM_CODE_CHARS.length)];
      }
      const exists = await this.store.checkRoomExists(fallbackCode);
      if (!exists) {
        return fallbackCode;
      }
    }
    throw new Error('Unable to allocate a unique 4-character room code');
  }

  // ─── Room Lifecycle ──────────────────────────────────────────────────

  async createRoom(
    hostUserId: string,
    hostUsername: string,
    avatarUrl?: string,
  ): Promise<Room> {
    for (let attempt = 0; attempt < 20; attempt++) {
      const code = await this.generateUniqueRoomCode();
      const created = await this.mutex.runExclusive(code, async () => {
        const exists = await this.store.checkRoomExists(code);
        if (exists) {
          return null;
        }
        const now = Date.now();
        const room: Room = {
          code,
          version: 1,
          hostUserId,
          createdAt: now,
          members: new Map([
            [
              hostUserId,
              {
                userId: hostUserId,
                username: hostUsername,
                avatarUrl,
                joinedAt: now,
                online: true,
                lastSeenAt: now,
                perms: {
                  queueAdd: true,
                  playback: true,
                  queueManage: true,
                },
              },
            ],
          ]),
          defaults: { ...DEFAULT_ROOM_PERMS },
          queue: [],
          history: [],
          nowPlaying: {
            item: null,
            status: 'idle',
            positionMs: 0,
            anchorServerTs: now,
            trackSeq: 0,
          },
        };

        this.store.setRoom(room);
        logger.info({ code, hostUserId, hostUsername }, 'Jam2 room created');
        return room;
      });

      if (created) {
        this.userActiveRoom.set(hostUserId, created.code);
        return created;
      }
    }
    throw new Error('Unable to create room after 20 attempts');
  }

  async getRoom(code: string): Promise<Room | null> {
    return this.store.getRoom(code.toUpperCase());
  }

  async joinRoom(
    code: string,
    userId: string,
    username: string,
    avatarUrl?: string,
  ): Promise<{ room: Room; events: Jam2Event[] } | { error: Jam2Error }> {
    const normalizedCode = code.trim().toUpperCase();

    // Check kick ban (10 minutes) in-memory or Redis
    let isBanned = false;
    const roomKicks = this.kickedUsers.get(normalizedCode);
    if (roomKicks) {
      const expiry = roomKicks.get(userId);
      if (expiry && expiry > Date.now()) {
        isBanned = true;
      }
    }

    if (!isBanned) {
      try {
        const client = getRedisClient();
        const ban = await client.get(`jam2:ban:${normalizedCode}:${userId}`);
        if (ban === '1') isBanned = true;
      } catch {
        // Fallback open if Redis is unavailable
      }
    }

    if (isBanned) {
      return {
        error: {
          code: 'FORBIDDEN',
          message: 'You were removed from this Jam by the host.',
        },
      };
    }

    return this.mutex.runExclusive(normalizedCode, async () => {
      const room = await this.store.getRoom(normalizedCode);
      if (!room) {
        return { error: { code: 'NOT_FOUND', message: 'Room not found' } };
      }

      const existingMember = room.members.get(userId);
      if (!existingMember) {
        let onlineCount = 0;
        for (const m of room.members.values()) {
          if (m.online) onlineCount++;
        }
        if (onlineCount >= MAX_ROOM_MEMBERS) {
          return {
            error: {
              code: 'ROOM_FULL',
              message: 'This Jam is full (20 people)',
            },
          };
        }
      }

      // Resume join for already-online member: do NOT bump version or broadcast
      if (existingMember && existingMember.online) {
        return { room, events: [] };
      }

      const now = Date.now();
      const res = applyCommand(
        room,
        {
          type: 'memberOnline',
          userId,
          username,
          avatarUrl,
        },
        'system',
        now,
      );

      if ('error' in res) {
        return res;
      }

      // If host rejoined, cancel any pending host handover timer
      if (userId === res.room.hostUserId) {
        this.cancelHostGraceTimer(normalizedCode);
      }

      // Call ensureHost right after every successful join
      this.ensureHostLocked(res.room, now);

      this.userActiveRoom.set(userId, res.room.code);
      this.store.setRoom(res.room);

      // Arm track-fallback timer if playing and not armed
      if (res.room.nowPlaying.status === 'playing' && res.room.nowPlaying.item) {
        if (!this.trackFallbackTimers.has(normalizedCode)) {
          this.updateTrackFallbackTimer(res.room);
        }
      }

      // Broadcast events and state
      if (res.events.length > 0) {
        for (const ev of res.events) {
          this.broadcastEvent(normalizedCode, ev);
        }
      }
      this.broadcastState(res.room);

      return res;
    });
  }

  async leaveRoom(
    code: string,
    userId: string,
  ): Promise<{ success: boolean; error?: Jam2Error }> {
    const normalizedCode = code.trim().toUpperCase();

    return this.mutex.runExclusive(normalizedCode, async () => {
      const room = await this.store.getRoom(normalizedCode);
      if (!room) {
        return { success: false, error: { code: 'NOT_FOUND', message: 'Room not found' } };
      }

      if (!room.members.has(userId)) {
        return { success: false, error: { code: 'NOT_MEMBER', message: 'Not a member of this room' } };
      }

      const isHost = room.hostUserId === userId;
      const now = Date.now();

      if (isHost) {
        this.cancelHostGraceTimer(normalizedCode);
      }

      // Apply memberLeave (reducer picks successor preferring online, falling back to offline)
      const leaveRes = applyCommand(
        room,
        { type: 'memberLeave', userId },
        'system',
        now,
      );

      if ('error' in leaveRes) {
        return { success: false, error: leaveRes.error };
      }

      const updatedRoom = leaveRes.room;

      if (updatedRoom.members.size === 0) {
        await this.destroyRoomLocked(normalizedCode, 'expired');
        return { success: true };
      }

      if (this.userActiveRoom.get(userId) === normalizedCode) {
        this.userActiveRoom.delete(userId);
      }

      this.store.setRoom(updatedRoom);
      for (const ev of leaveRes.events) {
        this.broadcastEvent(normalizedCode, ev);
      }
      this.broadcastState(updatedRoom);

      return { success: true };
    });
  }

  async endRoom(
    code: string,
    hostUserId: string,
  ): Promise<{ success: boolean; error?: Jam2Error }> {
    const normalizedCode = code.trim().toUpperCase();

    return this.mutex.runExclusive(normalizedCode, async () => {
      const room = await this.store.getRoom(normalizedCode);
      if (!room) {
        return { success: false, error: { code: 'NOT_FOUND', message: 'Room not found' } };
      }

      if (room.hostUserId !== hostUserId) {
        return {
          success: false,
          error: { code: 'FORBIDDEN', message: 'Only the host can end the Jam session' },
        };
      }

      await this.destroyRoomLocked(normalizedCode, 'ended');
      return { success: true };
    });
  }

  async precheckCommand(
    code: string,
    cmd: ClientCommand,
    userId: string,
  ): Promise<{ ok: true } | { ok: false; error: string; code: Jam2ErrorCode }> {
    const normalizedCode = code.trim().toUpperCase();
    const room = await this.store.getRoom(normalizedCode);
    if (!room) {
      return { ok: false, code: 'NOT_FOUND', error: 'Room not found' };
    }

    if (!room.members.has(userId)) {
      return { ok: false, code: 'FORBIDDEN', error: 'You are not a member of this Jam session' };
    }

    const permCheck = checkCommandPermission(room, userId, cmd);
    if (!permCheck.allowed) {
      return { ok: false, code: 'FORBIDDEN', error: permCheck.reason || 'Permission denied' };
    }

    return { ok: true };
  }

  async executeCommand(
    code: string,
    cmd: ClientCommand,
    actorUserId: string,
  ): Promise<{
    room: Room;
    events: Jam2Event[];
    applied?: boolean;
    added?: number;
    skipped?: number;
    skippedDuplicate?: number;
    skippedFull?: number;
  } | { error: Jam2Error }> {
    const normalizedCode = code.trim().toUpperCase();

    return this.mutex.runExclusive(normalizedCode, async () => {
      const room = await this.store.getRoom(normalizedCode);
      if (!room) {
        return { error: { code: 'NOT_FOUND', message: 'Room not found' } };
      }

      const now = Date.now();
      const res = applyCommand(room, cmd, actorUserId, now);
      if ('error' in res) {
        return res;
      }

      const nextRoom = res.room;

      // Skip persistence and broadcast if state is unchanged (no-op)
      if (nextRoom.version === room.version) {
        return {
          room: nextRoom,
          events: res.events,
          applied: res.applied,
          added: res.added,
          skipped: (res.skippedDuplicate ?? 0) + (res.skippedFull ?? 0),
          skippedDuplicate: res.skippedDuplicate,
          skippedFull: res.skippedFull,
        };
      }

      // Handle kick tracking for 10 minutes (in-memory + async Redis write)
      if (cmd.type === 'kick') {
        let kicks = this.kickedUsers.get(normalizedCode);
        if (!kicks) {
          kicks = new Map<string, number>();
          this.kickedUsers.set(normalizedCode, kicks);
        }
        kicks.set(cmd.userId, Date.now() + 10 * 60 * 1000);

        runSafely(`kickBan:${normalizedCode}:${cmd.userId}`, async () => {
          try {
            const client = getRedisClient();
            await client.set(`jam2:ban:${normalizedCode}:${cmd.userId}`, '1', 'EX', 600);
          } catch (err) {
            logger.warn({ err, code: normalizedCode, userId: cmd.userId }, 'Failed to persist kick ban to Redis');
          }
        });
      }

      this.store.setRoom(nextRoom);

      // Update track fallback timer if playback changed
      this.updateTrackFallbackTimer(nextRoom);

      // Check recommendations
      this.triggerRecommendationsIfNeeded(nextRoom);

      // Broadcast state and events
      this.broadcastState(nextRoom);
      for (const ev of res.events) {
        this.broadcastEvent(normalizedCode, ev);
      }

      return {
        room: nextRoom,
        events: res.events,
        applied: res.applied,
        added: res.added,
        skipped: (res.skippedDuplicate ?? 0) + (res.skippedFull ?? 0),
        skippedDuplicate: res.skippedDuplicate,
        skippedFull: res.skippedFull,
      };
    });
  }

  // ─── Socket Connection & Disconnect Handling ─────────────────────────

  registerSocket(socketId: string, code: string, userId: string, username: string): void {
    const normalizedCode = code.toUpperCase();
    this.socketMeta.set(socketId, { code: normalizedCode, userId, username });
    this.userActiveRoom.set(userId, normalizedCode);

    let roomMap = this.roomUserSockets.get(normalizedCode);
    if (!roomMap) {
      roomMap = new Map<string, Set<string>>();
      this.roomUserSockets.set(normalizedCode, roomMap);
    }

    let userSockets = roomMap.get(userId);
    if (!userSockets) {
      userSockets = new Set<string>();
      roomMap.set(userId, userSockets);
    }
    userSockets.add(socketId);

    this.store.getRoom(normalizedCode).then((room) => {
      if (room && room.hostUserId === userId) {
        this.cancelHostGraceTimer(normalizedCode);
      }
    });
  }

  deregisterUserSockets(code: string, userId: string): void {
    const normalizedCode = code.toUpperCase();
    const roomMap = this.roomUserSockets.get(normalizedCode);
    if (roomMap) {
      const userSockets = roomMap.get(userId);
      if (userSockets) {
        for (const socketId of userSockets) {
          const meta = this.socketMeta.get(socketId);
          if (meta && meta.code === normalizedCode) {
            this.socketMeta.delete(socketId);
          }
        }
        roomMap.delete(userId);
      }
      if (this.userActiveRoom.get(userId) === normalizedCode) {
        this.userActiveRoom.delete(userId);
      }
      if (roomMap.size === 0) {
        this.roomUserSockets.delete(normalizedCode);
      }
    }
  }

  handleSocketDisconnect(socketId: string): void {
    const meta = this.socketMeta.get(socketId);
    if (!meta) return;

    this.socketMeta.delete(socketId);
    this.cmdRateLimits.delete(socketId);
    this.timeRateLimits.delete(socketId);

    const { code, userId } = meta;

    const roomMap = this.roomUserSockets.get(code);
    if (!roomMap) return;

    const userSockets = roomMap.get(userId);
    if (!userSockets) return;

    userSockets.delete(socketId);
    if (userSockets.size > 0) {
      return;
    }

    if (this.userActiveRoom.get(userId) === code) {
      this.userActiveRoom.delete(userId);
    }

    roomMap.delete(userId);
    if (roomMap.size === 0) {
      this.roomUserSockets.delete(code);
    }

    runSafely(`handleSocketDisconnect:${code}:${userId}`, async () => {
      await this.mutex.runExclusive(code, async () => {
        const room = await this.store.getRoom(code);
        if (!room) return;

        const now = Date.now();
        const res = applyCommand(
          room,
          { type: 'memberOffline', userId },
          'system',
          now,
        );

        if ('room' in res && res.room.version !== room.version) {
          this.store.setRoom(res.room);
          this.broadcastState(res.room);

          if (res.room.hostUserId === userId) {
            this.startHostGraceTimer(code, userId);
          }
        }
      });
    });
  }

  // ─── Host Grace Period Timer (20s) ───────────────────────────────────

  private startHostGraceTimer(code: string, _oldHostUserId: string): void {
    this.cancelHostGraceTimer(code);

    const timer = setTimeout(() => {
      this.hostGraceTimers.delete(code);
      runSafely(`hostGraceExpiry:${code}`, async () => {
        await this.ensureHost(code);
      });
    }, 20000);

    timer.unref();
    this.hostGraceTimers.set(code, timer);
  }

  private cancelHostGraceTimer(code: string): void {
    const existing = this.hostGraceTimers.get(code);
    if (existing) {
      clearTimeout(existing);
      this.hostGraceTimers.delete(code);
    }
  }

  async ensureHost(code: string, now = Date.now()): Promise<void> {
    const normalizedCode = code.trim().toUpperCase();
    await this.mutex.runExclusive(normalizedCode, async () => {
      const room = await this.store.getRoom(normalizedCode, now);
      if (!room) return;
      this.ensureHostLocked(room, now);
    });
  }

  private ensureHostLocked(room: Room, now: number): void {
    const currentHost = room.members.get(room.hostUserId);
    if (!currentHost || (!currentHost.online && now - currentHost.lastSeenAt >= 20000)) {
      const onlineMembers = Array.from(room.members.values()).filter((m) => m.online);
      onlineMembers.sort((a, b) => a.joinedAt - b.joinedAt);

      if (onlineMembers.length > 0) {
        const nextHost = onlineMembers[0];
        if (room.hostUserId !== nextHost.userId) {
          logger.info(
            { code: room.code, oldHostUserId: room.hostUserId, newHostUserId: nextHost.userId },
            'Transferring host via ensureHost',
          );
          const handoverRes = applyCommand(
            room,
            { type: 'hostHandover', newHostUserId: nextHost.userId },
            'system',
            now,
          );
          if ('room' in handoverRes && handoverRes.room.version !== room.version) {
            this.store.setRoom(handoverRes.room);
            this.broadcastState(handoverRes.room);
            for (const ev of handoverRes.events) {
              this.broadcastEvent(handoverRes.room.code, ev);
            }
          }
        }
      }
    }
  }

  // ─── Track Fallback Timer ────────────────────────────────────────────

  private updateTrackFallbackTimer(room: Room): void {
    const existing = this.trackFallbackTimers.get(room.code);
    if (existing) {
      clearTimeout(existing);
      this.trackFallbackTimers.delete(room.code);
    }

    if (room.nowPlaying.status !== 'playing' || !room.nowPlaying.item) {
      return;
    }

    const durationSec = room.nowPlaying.item.song.duration;
    if (durationSec <= 0) {
      if (!this.loggedZeroDuration.has(room.code)) {
        this.loggedZeroDuration.add(room.code);
        logger.warn({ code: room.code }, 'Cannot set fallback timer for track with unknown duration (0)');
      }
      return;
    }

    const durationMs = durationSec * 1000;
    const now = Date.now();
    const expectedPos = getExpectedPosition(room.nowPlaying, now);
    const delay = Math.max(500, durationMs - expectedPos + 5000);

    const timer = setTimeout(() => {
      this.trackFallbackTimers.delete(room.code);
      runSafely(`trackFallbackTimer:${room.code}`, async () => {
        await this.mutex.runExclusive(room.code, async () => {
          const freshRoom = await this.store.getRoom(room.code);
          if (
            !freshRoom ||
            freshRoom.nowPlaying.status !== 'playing' ||
            !freshRoom.nowPlaying.item ||
            freshRoom.nowPlaying.trackSeq !== room.nowPlaying.trackSeq
          ) {
            return;
          }

          logger.debug(
            { code: room.code, trackSeq: room.nowPlaying.trackSeq },
            'Track fallback timer triggered trackEnded',
          );

          const res = applyCommand(
            freshRoom,
            {
              code: room.code,
              type: 'trackEnded',
              trackSeq: freshRoom.nowPlaying.trackSeq,
            },
            'system',
            Date.now(),
          );

          if ('room' in res) {
            this.store.setRoom(res.room);
            this.updateTrackFallbackTimer(res.room);
            this.triggerRecommendationsIfNeeded(res.room);
            this.broadcastState(res.room);
            for (const ev of res.events) {
              this.broadcastEvent(room.code, ev);
            }
          }
        });
      });
    }, delay);

    timer.unref();
    this.trackFallbackTimers.set(room.code, timer);
  }

  // ─── Recommendations Side-Effect ────────────────────────────────────

  triggerRecommendationsIfNeeded(room: Room): void {
    if (!room.nowPlaying.item) return;

    const userAddedCount = room.queue.filter((q) => !q.recommended).length;
    const recCount = room.queue.filter((q) => q.recommended).length;

    // Only fetch when recommended items in queue < 3 AND user items <= 1
    if (userAddedCount > 1 || recCount >= 3) return;

    // Check 30s failure backoff (Task F11.d)
    const failedAt = this.recsFailedAt.get(room.code);
    if (failedAt && Date.now() - failedAt < 30_000) return;

    const lastSeeded = this.recsSeededForTrackSeq.get(room.code);
    if (lastSeeded === room.nowPlaying.trackSeq) return;

    if (this.inflightRecs.has(room.code)) return;
    this.inflightRecs.add(room.code);

    runSafely(`fetchRecs:${room.code}:${room.nowPlaying.trackSeq}`, async () => {
      try {
        const song = room.nowPlaying.item!.song;
        const artist = song.artists?.[0]?.name;
        const excludeIds = [
          song.id,
          ...room.queue.map((q) => q.song.id),
        ];

        // Fetch OUTSIDE mutex lock
        const candidates = await this.fetchRelatedSongs(
          song.id,
          song.providerId,
          song.title,
          artist,
          { limit: 10, excludeIds, userId: `jam:${room.code}` },
        );

        this.recsSeededForTrackSeq.set(room.code, room.nowPlaying.trackSeq);

        // Apply INSIDE mutex lock
        await this.mutex.runExclusive(room.code, async () => {
          const freshRoom = await this.store.getRoom(room.code);
          if (
            !freshRoom ||
            freshRoom.nowPlaying.trackSeq !== room.nowPlaying.trackSeq
          ) {
            return;
          }

          const res = applyCommand(
            freshRoom,
            {
              type: 'recsAdded',
              forTrackSeq: room.nowPlaying.trackSeq,
              songs: candidates,
            },
            'system',
            Date.now(),
          );

          if ('room' in res && res.room.version !== freshRoom.version) {
            this.recsFailedAt.delete(room.code);
            this.store.setRoom(res.room);
            this.broadcastState(res.room);
          }
        });
      } catch (err) {
        this.recsFailedAt.set(room.code, Date.now());
        logger.warn(
          { err, code: room.code },
          'Failed to fetch recommendations for jam2 room (swallowed)',
        );
      } finally {
        this.inflightRecs.delete(room.code);
      }
    });
  }

  // ─── Pruning & Expiry Background Task ────────────────────────────────

  async pruneActiveRooms(now: number = Date.now()): Promise<void> {
    const rooms = this.store.getAllActiveRooms();

    for (const r of rooms) {
      await this.mutex.runExclusive(r.code, async () => {
        // Re-fetch room inside lock to ensure freshness and skip if room destroyed
        const room = await this.store.getRoom(r.code);
        if (!room) return;

        // Prune non-host members offline >10 minutes
        const membersToPrune = Array.from(room.members.values()).filter(
          (m) =>
            m.userId !== room.hostUserId &&
            !m.online &&
            now - m.lastSeenAt > 10 * 60 * 1000,
        );

        for (const m of membersToPrune) {
          const res = applyCommand(
            room,
            { type: 'memberLeave', userId: m.userId },
            'system',
            now,
          );
          if ('room' in res) {
            if (this.userActiveRoom.get(m.userId) === room.code) {
              this.userActiveRoom.delete(m.userId);
            }
            this.store.setRoom(res.room);
            this.broadcastState(res.room);
            for (const ev of res.events) {
              this.broadcastEvent(room.code, ev);
            }
          }
        }

        // Ensure host handover if host is offline > 20s
        this.ensureHostLocked(room, now);

        // Check room expiry (>30 minutes all offline or 0 members)
        const allOffline = Array.from(room.members.values()).every(
          (m) => !m.online,
        );
        if (allOffline) {
          const longestInactive = Math.max(
            ...Array.from(room.members.values()).map((m) => m.lastSeenAt),
            room.createdAt,
          );
          if (
            room.members.size === 0 ||
            now - longestInactive > 30 * 60 * 1000
          ) {
            logger.info({ code: room.code }, 'Jam2 room expired due to inactivity');
            await this.destroyRoomLocked(room.code, 'expired');
          }
        }
      });
    }

    // Periodic sweep of rate-limits and kicks
    for (const [key, timestamps] of this.cmdRateLimits.entries()) {
      const fresh = timestamps.filter((ts) => now - ts < 10000);
      if (fresh.length === 0) this.cmdRateLimits.delete(key);
      else this.cmdRateLimits.set(key, fresh);
    }
    for (const [key, timestamps] of this.createRateLimits.entries()) {
      const fresh = timestamps.filter((ts) => now - ts < 60000);
      if (fresh.length === 0) this.createRateLimits.delete(key);
      else this.createRateLimits.set(key, fresh);
    }
    for (const [key, timestamps] of this.joinFailRateLimits.entries()) {
      const fresh = timestamps.filter((ts) => now - ts < 60000);
      if (fresh.length === 0) this.joinFailRateLimits.delete(key);
      else this.joinFailRateLimits.set(key, fresh);
    }
    for (const [key, timestamps] of this.timeRateLimits.entries()) {
      const fresh = timestamps.filter((ts) => now - ts < 60000);
      if (fresh.length === 0) this.timeRateLimits.delete(key);
      else this.timeRateLimits.set(key, fresh);
    }
    for (const [code, kicks] of this.kickedUsers.entries()) {
      for (const [userId, expiry] of kicks.entries()) {
        if (now >= expiry) kicks.delete(userId);
      }
      if (kicks.size === 0) this.kickedUsers.delete(code);
    }
    for (const code of this.loggedZeroDuration) {
      if (!this.store.hasRoom(code)) {
        this.loggedZeroDuration.delete(code);
      }
    }
    for (const code of this.recsSeededForTrackSeq.keys()) {
      if (!this.store.hasRoom(code)) {
        this.recsSeededForTrackSeq.delete(code);
      }
    }
    for (const code of this.inflightRecs) {
      if (!this.store.hasRoom(code)) {
        this.inflightRecs.delete(code);
      }
    }
    for (const code of this.lastTTLRefresh.keys()) {
      if (!this.store.hasRoom(code)) {
        this.lastTTLRefresh.delete(code);
      }
    }
  }

  private startBackgroundJobs(): void {
    // 30s prune interval
    this.pruneInterval = setInterval(() => {
      runSafely('jam2:pruneInterval', () => this.pruneActiveRooms());
    }, 30000);
    this.pruneInterval.unref();

    // Heartbeat every 10s: broadcast lighter jam2:tick to rooms with online members
    this.heartbeatInterval = setInterval(() => {
      runSafely('jam2:heartbeatInterval', () => {
        const rooms = this.store.getAllActiveRooms();
        const now = Date.now();
        for (const room of rooms) {
          const hasOnline = Array.from(room.members.values()).some(
            (m) => m.online,
          );
          if (hasOnline) {
            this.broadcastTick(room);

            // Periodic Redis TTL refresh every 5 minutes for rooms with active members
            if (now - (this.lastTTLRefresh.get(room.code) ?? 0) > 5 * 60 * 1000) {
              this.lastTTLRefresh.set(room.code, now);
              this.store.refreshRoomTTL(room.code).catch(() => {});
            }
          }
        }
      });
    }, 10000);
    this.heartbeatInterval.unref();
  }

  async destroyRoom(code: string, reason: 'ended' | 'expired'): Promise<void> {
    const normalizedCode = code.toUpperCase();
    await this.mutex.runExclusive(normalizedCode, async () => {
      await this.destroyRoomLocked(normalizedCode, reason);
    });
  }

  private async destroyRoomLocked(normalizedCode: string, reason: 'ended' | 'expired'): Promise<void> {
    this.cancelHostGraceTimer(normalizedCode);

    const fallbackTimer = this.trackFallbackTimers.get(normalizedCode);
    if (fallbackTimer) {
      clearTimeout(fallbackTimer);
      this.trackFallbackTimers.delete(normalizedCode);
    }

    if (this.io) {
      this.io.to(`jam2:${normalizedCode}`).emit('jam2:closed', { reason });
      if (typeof (this.io as any).in === 'function') {
        const roomScope = (this.io as any).in(`jam2:${normalizedCode}`);
        if (roomScope && typeof roomScope.socketsLeave === 'function') {
          roomScope.socketsLeave(`jam2:${normalizedCode}`);
        }
      }
    }

    // Clean up socketMeta for all sockets belonging to this room
    const roomMap = this.roomUserSockets.get(normalizedCode);
    if (roomMap) {
      for (const userSockets of roomMap.values()) {
        for (const sId of userSockets) {
          const meta = this.socketMeta.get(sId);
          if (meta && meta.code === normalizedCode) {
            this.socketMeta.delete(sId);
          }
        }
      }
    }

    this.roomUserSockets.delete(normalizedCode);
    for (const [uId, rCode] of this.userActiveRoom.entries()) {
      if (rCode === normalizedCode) {
        this.userActiveRoom.delete(uId);
      }
    }
    this.recsSeededForTrackSeq.delete(normalizedCode);
    this.recsFailedAt.delete(normalizedCode);
    this.inflightRecs.delete(normalizedCode);
    this.kickedUsers.delete(normalizedCode);
    this.loggedZeroDuration.delete(normalizedCode);
    this.lastTTLRefresh.delete(normalizedCode);
    await this.store.deleteRoom(normalizedCode);
  }

  // ─── Socket.IO Broadcast Helpers ─────────────────────────────────────

  broadcastState(room: Room): void {
    if (!this.io) return;
    const snapshot: RoomSnapshot = serializeRoom(room, Date.now());
    this.io.to(`jam2:${room.code}`).emit('jam2:state', snapshot);
  }

  broadcastTick(room: Room): void {
    if (!this.io) return;
    const tick: Jam2Tick = {
      code: room.code,
      version: room.version,
      serverNow: Date.now(),
      nowPlaying: {
        status: room.nowPlaying.status,
        positionMs: room.nowPlaying.positionMs,
        anchorServerTs: room.nowPlaying.anchorServerTs,
        trackSeq: room.nowPlaying.trackSeq,
        qid: room.nowPlaying.item?.qid ?? null,
      },
    };
    this.io.to(`jam2:${room.code}`).emit('jam2:tick', tick);
  }

  broadcastEvent(code: string, event: Jam2Event): void {
    if (!this.io) return;
    this.io.to(`jam2:${code}`).emit('jam2:event', event);
  }

  notifyServerRestart(): void {
    if (!this.io) return;
    for (const room of this.store.getAllActiveRooms()) {
      this.broadcastEvent(room.code, { kind: 'server_restarting' });
    }
  }

  // ─── Lifecycle / Teardown (Tests & Shutdown) ─────────────────────────

  stop(): void {
    if (this.pruneInterval) {
      clearInterval(this.pruneInterval);
      this.pruneInterval = null;
    }
    if (this.heartbeatInterval) {
      clearInterval(this.heartbeatInterval);
      this.heartbeatInterval = null;
    }
    for (const timer of this.hostGraceTimers.values()) {
      clearTimeout(timer);
    }
    this.hostGraceTimers.clear();

    for (const timer of this.trackFallbackTimers.values()) {
      clearTimeout(timer);
    }
    this.trackFallbackTimers.clear();
  }
}

export const jam2Manager = new Jam2Manager();
