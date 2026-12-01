import { z } from 'zod';

export const searchSchema = z.object({
  query: z.object({
    q: z.string().min(1, 'Query is required'),
    provider: z.string().optional(),
    page: z.coerce.number().int().positive().default(1),
    limit: z.coerce.number().int().positive().max(50).default(20),
  }),
});

export const streamSchema = z.object({
  query: z.object({
    id: z.string().optional(),
    ref: z.string().optional(),
    provider: z.string().optional(),
    quality: z.enum(['high', 'medium', 'low']).default('high'),
  }).refine((data) => data.id || data.ref, {
    message: "Either 'id' or 'ref' must be provided",
  }),
});

export const idParamSchema = z.object({
  id: z.string().min(1, 'ID is required'),
});

export const artistSongsSchema = z.object({
  query: z.object({
    provider: z.string().optional(),
    page: z.coerce.number().int().positive().default(1),
    limit: z.coerce.number().int().positive().max(50).default(30),
  }),
});

export const artistRadioSchema = z.object({
  query: z.object({
    name: z.string().max(200).optional(),
    provider: z.string().optional(),
    limit: z.coerce.number().int().positive().max(40).default(20),
    excludeIds: z.string().max(4000).optional(),
  }),
});

export const relatedSchema = z.object({
  query: z.object({
    songId: z.string().min(1).optional(),
    id: z.string().min(1).optional(),
    provider: z.string().optional(),
    title: z.string().max(300).optional(),
    artist: z.string().max(300).optional(),
    limit: z.coerce.number().int().positive().max(30).default(10),
    excludeIds: z.string().max(4000).optional(),
  }).refine((data) => data.songId || data.id, {
    message: "Either 'songId' or 'id' must be provided",
  }),
});
