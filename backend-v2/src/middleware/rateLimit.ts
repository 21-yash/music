import { Request, Response, NextFunction, RequestHandler } from 'express';
import rateLimit, { ipKeyGenerator } from 'express-rate-limit';
import { RedisStore } from 'rate-limit-redis';
import { getRedisClient } from '../config/redis';
import { TooManyRequestsError, ServiceUnavailableError } from '../utils/errors';
import { logger } from '../utils/logger';

interface LazyLimiterOptions {
  windowMs: number;
  limit: number;
  keyPrefix: string;
  keyGenerator?: (req: Request) => string;
  skip?: (req: Request) => boolean;
  skipSuccessfulRequests?: boolean;
  enableInTest?: boolean;
  customStore?: any;
  failClosed?: boolean;
  timeoutMs?: number;
}

const lastLimiterWarnMap = new Map<string, number>();

/**
 * Creates a rate limiter middleware that is initialized lazily on the first request.
 * This prevents calling getRedisClient() during module import time before Redis is connected.
 * In test mode (NODE_ENV === 'test'), rate limiting is bypassed unless enableInTest is set.
 *
 * Task H7 / B11 / M2:
 * - Guard timeout (default 750ms, 2000ms for sensitive auth) to ensure an idle/stalled Redis connection cannot block requests indefinitely.
 * - On timeout, auth routes with failClosed: true (login, login_ip, register) return 503 ServiceUnavailableError to prevent unthrottled
 *   brute-force attacks during an outage.
 * - Auth refresh and non-auth routes (music, stream, sports, global) fail open so user experiences minimal disruption.
 *
 * Late 429 limitation:
 * When Redis is slow (>timeoutMs) but eventually resolves, the in-flight Redis command completes in the
 * background and increments the count. However, since the HTTP request already timed out and either
 * failed open or returned 503, the 429 cannot be applied retroactively to that already-handled request.
 * Subsequent requests within the window will see the incremented count.
 */
export function createLazyLimiter(options: LazyLimiterOptions): RequestHandler {
  let limiterInstance: RequestHandler | null = null;
  const timeoutMs = options.timeoutMs ?? 750;

  return (req: Request, res: Response, next: NextFunction) => {
    if (process.env.NODE_ENV === 'test' && !options.enableInTest) {
      return next();
    }

    if (!limiterInstance) {
      limiterInstance = rateLimit({
        windowMs: options.windowMs,
        limit: options.limit,
        standardHeaders: true,
        legacyHeaders: false,
        passOnStoreError: true, // Allow traffic if Redis becomes unavailable
        validate: {
          creationStack: false,
        },
        skip: options.skip,
        skipSuccessfulRequests: options.skipSuccessfulRequests,
        keyGenerator: options.keyGenerator,
        store: options.customStore || new RedisStore({
          sendCommand: async (cmd: string, ...args: string[]) => {
            try {
              return (await getRedisClient().call(cmd, ...args)) as any;
            } catch (err) {
              // Invalidate cached limiter so store re-initializes on Redis recovery
              limiterInstance = null;
              throw err;
            }
          },
          prefix: `rl:${options.keyPrefix}:`,
        }),
        handler: (req, _res, next) => {
          logger.warn({ ip: req.ip, path: req.path }, 'Rate limit exceeded');
          next(new TooManyRequestsError('Rate limit exceeded. Please try again later.'));
        },
      });
    }

    let called = false;
    const startMs = Date.now();

    const safeNext = (err?: any) => {
      if (called) return;
      called = true;
      if (timeoutTimer) clearTimeout(timeoutTimer);
      const waitMs = Date.now() - startMs;
      (req as any).limiterWaitMs = ((req as any).limiterWaitMs || 0) + waitMs;
      next(err);
    };

    const timeoutTimer = setTimeout(() => {
      if (called) return;
      called = true;
      const now = Date.now();
      const lastWarn = lastLimiterWarnMap.get(options.keyPrefix) || 0;
      const shouldFailClosed = Boolean(options.failClosed);

      if (now - lastWarn >= 60_000) {
        lastLimiterWarnMap.set(options.keyPrefix, now);
        logger.warn(
          { limiter: options.keyPrefix, path: req.path, failClosed: shouldFailClosed },
          `Rate limiter '${options.keyPrefix}' timed out after ${timeoutMs}ms; ${shouldFailClosed ? 'failing closed (503)' : 'failing open'}`
        );
      }
      const waitMs = now - startMs;
      (req as any).limiterWaitMs = ((req as any).limiterWaitMs || 0) + waitMs;

      if (shouldFailClosed) {
        next(new ServiceUnavailableError('Authentication service temporarily unavailable. Please try again.'));
      } else {
        next();
      }
    }, timeoutMs);

    try {
      limiterInstance(req, res, safeNext);
    } catch (err) {
      safeNext(err);
    }
  };
}

// ─── Exported Limiter Middlewares ─────────────────────────────────────

/** Global: 1000 req / 15 min per IP, skipping health checks */
export const globalLimiter = createLazyLimiter({
  windowMs: 15 * 60 * 1000,
  limit: 1000,
  keyPrefix: 'global',
  skip: (req) => req.originalUrl.split('?')[0] === '/api/v1/health',
});

/** Music routes general: 120 req / 1 min per IP */
export const musicLimiter = createLazyLimiter({
  windowMs: 60 * 1000,
  limit: 120,
  keyPrefix: 'music',
});

/** Music search: 120 req / 1 min per IP */
export const searchLimiter = createLazyLimiter({
  windowMs: 60 * 1000,
  limit: 120,
  keyPrefix: 'search',
});

/** Music stream: 120 req / 1 min per IP */
export const streamLimiter = createLazyLimiter({
  windowMs: 60 * 1000,
  limit: 120,
  keyPrefix: 'stream',
});

/** Sports routes: 120 req / 1 min per IP */
export const sportsLimiter = createLazyLimiter({
  windowMs: 60 * 1000,
  limit: 120,
  keyPrefix: 'sports',
});

/** Public Jam room preview: 60 req / 1 min per IP */
export const jamPreviewLimiter = createLazyLimiter({
  windowMs: 60 * 1000,
  limit: 60,
  keyPrefix: 'jam_preview',
});

/** Auth login (per IP + account): 10 req / 15 min, skip successful logins */
export const loginLimiter = createLazyLimiter({
  windowMs: 15 * 60 * 1000,
  limit: 10,
  keyPrefix: 'login',
  failClosed: true,
  timeoutMs: 2000,
  keyGenerator: (req) => `${ipKeyGenerator(req.ip ?? 'unknown')}:${String(req.body?.login ?? '').trim().toLowerCase()}`,
  skipSuccessfulRequests: true,
});

/** Auth login (per IP): 30 req / 15 min */
export const loginIpLimiter = createLazyLimiter({
  windowMs: 15 * 60 * 1000,
  limit: 30,
  keyPrefix: 'login_ip',
  failClosed: true,
  timeoutMs: 2000,
});

/** Auth register: 5 req / 1 hour per IP */
export const registerLimiter = createLazyLimiter({
  windowMs: 60 * 60 * 1000,
  limit: 5,
  keyPrefix: 'register',
  failClosed: true,
  timeoutMs: 2000,
});

/** Auth refresh: 30 req / 15 min per IP */
export const refreshLimiter = createLazyLimiter({
  windowMs: 15 * 60 * 1000,
  limit: 30,
  keyPrefix: 'refresh',
});
