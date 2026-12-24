// A stand-in for the parts of Google that Code.gs needs, so that it can be tested without an account.
import { createHash, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import vm from 'node:vm';

/** Loads Code.gs the way Google does, with `secret` filled in the way Glaud does. */
export function loadScript(secret) {
  const drive = new Map(); // id -> folder, each with its files
  const properties = new Map();
  const iterator = (items) => ({ hasNext: () => items.length > 0, next: () => items.shift() });

  const newFile = (blob) => {
    const file = {
      trashed: false,
      created: new Date(),
      getName: () => blob.name,
      getBlob: () => ({ getBytes: () => [...blob.bytes] }),
      getDateCreated: () => file.created,
      setTrashed: (trashed) => { file.trashed = trashed; },
    };
    return file;
  };
  const newFolder = (name) => {
    const files = [];
    const folder = {
      name, files, trashed: false, id: randomUUID(),
      getId: () => folder.id,
      isTrashed: () => folder.trashed,
      createFile: (blob) => { files.push(newFile(blob)); },
      getFiles: () => iterator(files.filter((file) => !file.trashed)),
      getFilesByName: (wanted) => iterator(files.filter((file) => !file.trashed && file.getName() === wanted)),
    };
    drive.set(folder.id, folder);
    return folder;
  };

  const context = vm.createContext({
    DriveApp: {
      createFolder: newFolder,
      getFolderById: (id) => { if (!drive.has(id)) throw new Error('No item with the given ID could be found.'); return drive.get(id); },
    },
    PropertiesService: { getScriptProperties: () => ({ getProperty: (key) => properties.get(key) ?? null, setProperty: (key, value) => properties.set(key, value) }) },
    LockService: { getScriptLock: () => ({ waitLock: () => {}, releaseLock: () => {} }) },
    Utilities: {
      // Apps Script has signed bytes, like Java.
      base64Decode: (text) => [...new Int8Array(Buffer.from(text, 'base64'))],
      base64Encode: (bytes) => Buffer.from(Int8Array.from(bytes).buffer).toString('base64'),
      newBlob: (bytes, type, name) => ({ bytes, type, name }),
    },
    ContentService: {
      MimeType: { JSON: 'application/json' },
      createTextOutput: (text) => ({ text, type: 'text/plain', setMimeType(type) { this.type = type; return this; } }),
    },
  });
  const source = readFileSync(new URL('../Code.gs', import.meta.url), 'utf8').replace(/const SECRET = '.*';/, `const SECRET = '${secret}';`);
  vm.runInContext(source, context);
  return { drive, post: (body) => context.doPost({ postData: { contents: body } }), get: () => context.doGet() };
}

/** Serves the script like Google serves a web app: the answer to a request is an address where the reply can be picked up. */
export function serve(script) {
  const replies = new Map();
  const server = createServer((request, response) => {
    const url = new URL(request.url, 'http://localhost');
    if (request.method === 'GET' && url.pathname === '/macros/echo') {
      const reply = replies.get(url.searchParams.get('user_content_key'));
      if (!reply) return response.writeHead(404).end();
      return response.writeHead(200, { 'Content-Type': `${reply.type}; charset=utf-8` }).end(reply.text);
    }
    if (request.method !== 'POST') return response.writeHead(405).end();
    const chunks = [];
    request.on('data', (chunk) => chunks.push(chunk)).on('end', () => {
      const key = createHash('sha256').update(randomUUID()).digest('hex');
      replies.set(key, script.post(Buffer.concat(chunks).toString('utf8')));
      response.writeHead(302, { Location: `/macros/echo?user_content_key=${key}`, 'Content-Type': 'text/html' }).end('<HTML>Moved Temporarily</HTML>');
    });
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server)));
}
