import { Router } from 'express';
import * as jamController from '../controllers/jamController';
import { validate } from '../middleware/validate';
import { jamPreviewLimiter } from '../middleware/rateLimit';
import { jamCodeParamSchema } from './schemas/jamSchemas';

const router = Router();

/** Public Jam room preview metadata for shared web links */
router.get(
  '/preview/:code',
  jamPreviewLimiter,
  validate({ params: jamCodeParamSchema }),
  jamController.getRoomPreview,
);

router.get(
  '/:code',
  jamPreviewLimiter,
  validate({ params: jamCodeParamSchema }),
  jamController.getRoomPreview,
);

export default router;
