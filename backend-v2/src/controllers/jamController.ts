import { Request, Response, NextFunction } from 'express';
import { jam2Manager } from '../jam2/manager';
import { sendSuccess } from '../utils/response';

export interface JamRoomPreview {
  active: boolean;
  code: string;
  memberCount: number;
  currentTrack: {
    title: string;
    artist: string;
    imageUrl: string | null;
  } | null;
}

/**
 * Public Jam room preview controller.
 *
 * Returns non-sensitive room status (whether the room is live, member count,
 * and current track title/artist/art) for web share link previews without
 * exposing user IDs, usernames, or private room state.
 */
export async function getRoomPreview(
  req: Request,
  res: Response,
  next: NextFunction,
): Promise<void> {
  try {
    const code = String(req.params.code ?? '').trim().toUpperCase();
    const room = await jam2Manager.getRoom(code);

    if (!room) {
      const payload: JamRoomPreview = {
        active: false,
        code,
        memberCount: 0,
        currentTrack: null,
      };
      sendSuccess(res, payload);
      return;
    }

    let onlineCount = 0;
    for (const member of room.members.values()) {
      if (member.online) onlineCount += 1;
    }
    const memberCount = onlineCount > 0 ? onlineCount : room.members.size;

    const currentSong = room.nowPlaying.item?.song ?? null;
    const currentTrack = currentSong
      ? {
          title: currentSong.title,
          artist:
            currentSong.artists
              .map((a) => a.name)
              .filter(Boolean)
              .join(', ') || 'Unknown Artist',
          imageUrl: currentSong.imageUrl ?? null,
        }
      : null;

    const payload: JamRoomPreview = {
      active: true,
      code: room.code,
      memberCount,
      currentTrack,
    };

    sendSuccess(res, payload);
  } catch (error) {
    next(error);
  }
}
