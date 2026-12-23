// The sources import './x.ts', which JSR requires. The compiler turns that into
// './x.js' in the JavaScript but not in the .d.ts files, where TypeScript 4
// cannot read it and silently treats the whole package as `any`.
import { readFile, readdir, writeFile } from 'node:fs/promises';

const dist = new URL('../dist/', import.meta.url);
for (const name of await readdir(dist)) {
  if (!name.endsWith('.d.ts')) continue;
  const file = new URL(name, dist);
  const text = await readFile(file, 'utf8');
  await writeFile(file, text.replace(/( from '\.\/[\w-]+)\.ts';/g, "$1.js';"));
}
