import { build } from 'esbuild';
import { mkdtempSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

const outDir = mkdtempSync(join(process.cwd(), '.tmp-fe-test-'));
try {
  await build({
    entryPoints: ['tests/ui-and-api.test.tsx'],
    outfile: join(outDir, 'ui-and-api.test.mjs'),
    bundle: true,
    platform: 'node',
    format: 'esm',
    packages: 'external',
  });
  const res = spawnSync(process.execPath, ['--test', join(outDir, 'ui-and-api.test.mjs')], {
    stdio: 'inherit',
  });
  process.exitCode = res.status ?? 1;
} finally {
  rmSync(outDir, { recursive: true, force: true });
}
