// Imports the package by name, so it also works from a project that installed
// the packed tarball.
import { Seadanse, VERSION } from 'seadanse';

const client = new Seadanse({ apiKey: 'smoke-test' });
if (typeof client.generateVideo !== 'function')
  throw new Error('generateVideo is missing');
console.log(`seadanse ${VERSION} loaded on Node ${process.version}`);
