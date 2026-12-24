// Runs the relay on this computer only, for the tests of the app: node relay/test/serve.mjs <secret>
import { loadScript, serve } from './google.mjs';

const server = await serve(loadScript(process.argv[2]));
console.log(`http://127.0.0.1:${server.address().port}/macros/s/test/exec`);
process.stdin.resume().on('end', () => process.exit()); // never outlives the test that started it
