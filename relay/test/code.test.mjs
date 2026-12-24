// Run with: node --test relay/test/*.test.mjs
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { loadScript } from './google.mjs';

const secret = 'a'.repeat(64);
const setUp = () => {
  const script = loadScript(secret);
  const ask = (request) => JSON.parse(script.post(JSON.stringify({ secret, ...request })).text);
  return { script, ask, files: () => ask({ action: 'list' }).files };
};
const base64 = (text) => Buffer.from(text).toString('base64');
const JOB = '20261225-090000-ab2c.job-100';

test('keeps files until they are deleted', () => {
  const { ask, files } = setUp();
  const everyByte = Buffer.from(Array.from({ length: 256 }, (_, i) => i)).toString('base64');
  assert.deepEqual(ask({ action: 'put', name: JOB, data: everyByte }), {});
  assert.deepEqual(files(), [JOB]);
  assert.equal(ask({ action: 'get', name: JOB }).data, everyByte);
  ask({ action: 'delete', names: [JOB, '20261225-090000-ab2c.audio-100-1'] });
  assert.deepEqual(files(), []);
  assert.equal(ask({ action: 'get', name: JOB }).data, null);
});

test('replaces a file of the same name', () => {
  const { ask, files } = setUp();
  ask({ action: 'put', name: JOB, data: base64('old') });
  ask({ action: 'put', name: JOB, data: base64('new') });
  assert.deepEqual(files(), [JOB]);
  assert.equal(ask({ action: 'get', name: JOB }).data, base64('new'));
});

test('answers nobody without the secret', () => {
  const { script } = setUp();
  for (const wrong of ['', 'b'.repeat(64), undefined, null, ['a'.repeat(64)]]) {
    const reply = JSON.parse(script.post(JSON.stringify({ secret: wrong, action: 'list' })).text);
    assert.match(reply.error, /another secret/);
    assert.equal(reply.files, undefined);
  }
  assert.match(JSON.parse(script.post('not json').text).error, /JSON/);
});

test('refuses to work before Glaud has filled in a secret', () => {
  const script = loadScript('filled in by Glaud');
  assert.match(JSON.parse(script.post(JSON.stringify({ secret: 'filled in by Glaud', action: 'list' })).text).error, /another secret/);
});

test('only touches files with names Glaud uses', () => {
  const { ask } = setUp();
  for (const name of ['My essay.docx', '../x', '', 'a.b.c', undefined]) {
    for (const action of ['get', 'put']) assert.match(ask({ action, name, data: '' }).error, /Not a name/);
    assert.match(ask({ action: 'delete', names: [name] }).error, /Not a name/);
  }
  assert.match(ask({ action: 'toString' }).error, /Unknown action/);
});

test('makes one folder, and a new one if that is thrown away', () => {
  const { script, ask, files } = setUp();
  files();
  files();
  assert.equal(script.drive.size, 1);
  [...script.drive.values()][0].trashed = true;
  assert.deepEqual(ask({ action: 'put', name: JOB, data: base64('x') }), {});
  assert.equal(script.drive.size, 2);
  assert.deepEqual(files(), [JOB]);
});

test('clears out files nobody came for', () => {
  const { script, ask, files } = setUp();
  ask({ action: 'put', name: JOB, data: base64('x') });
  const [file] = [...script.drive.values()][0].files;
  file.created = new Date(Date.now() - 13 * 24 * 3_600_000);
  assert.deepEqual(files(), [JOB]);
  file.created = new Date(Date.now() - 15 * 24 * 3_600_000);
  assert.deepEqual(files(), []);
  assert.equal(file.trashed, true);
});

test('says hello in a browser', () => assert.match(setUp().script.get().text, /is running/));
