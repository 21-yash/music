import { z } from 'zod';

export const jamCodeParamSchema = z.object({
  code: z
    .string()
    .trim()
    .transform((value) => value.toUpperCase())
    .refine((value) => /^[A-Z0-9]{4}$/.test(value), {
      message: 'Jam room code must be 4 alphanumeric characters',
    }),
});
