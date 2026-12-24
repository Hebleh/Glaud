/**
 * Glaud's relay: a mailbox in your own Google Drive that your devices can reach from any network.
 *
 * Everything is encrypted before it gets here, so neither this script nor Google can read it. The secret only decides
 * who may use the mailbox. Glaud fills it in when you copy this script from its settings. Setup: docs/RELAY.md
 */
const SECRET = 'filled in by Glaud';
const FOLDER = 'Glaud relay';
const KEEP_DAYS = 14;

function doPost(event) {
  try {
    const request = JSON.parse(event.postData.contents);
    if (SECRET.length < 32 || request.secret !== SECRET) throw new Error('This script has another secret. Copy it from Glaud again.');
    return reply(handle(request));
  } catch (e) {
    return reply({ error: e.message });
  }
}

/** For checking in a browser that the script is there. */
function doGet() {
  return ContentService.createTextOutput('The Glaud relay is running.');
}

function handle({ action, name, names, data }) {
  switch (action) {
    case 'list':
      return { files: list() };
    case 'get': {
      const files = find(name);
      return { data: files.length ? Utilities.base64Encode(files[0].getBlob().getBytes()) : null };
    }
    case 'put': {
      const old = find(name);
      mailbox().createFile(Utilities.newBlob(Utilities.base64Decode(data), 'application/octet-stream', name));
      old.forEach((file) => file.setTrashed(true));
      return {};
    }
    case 'delete':
      names.forEach((each) => find(each).forEach((file) => file.setTrashed(true)));
      return {};
    default:
      throw new Error('Unknown action');
  }
}

/** Also clears out what nobody came for. The sender still has the recording, and sends it again if it is still needed. */
function list() {
  const oldest = Date.now() - KEEP_DAYS * 24 * 60 * 60 * 1000;
  const names = [];
  for (const files = mailbox().getFiles(); files.hasNext(); ) {
    const file = files.next();
    if (file.getDateCreated().getTime() < oldest) file.setTrashed(true);
    else names.push(file.getName());
  }
  return names;
}

function find(name) {
  if (!/^[0-9a-z-]{1,64}\.[0-9a-z-]{1,64}$/.test(name)) throw new Error('Not a name Glaud uses');
  const found = [];
  for (const files = mailbox().getFilesByName(name); files.hasNext(); ) found.push(files.next());
  return found;
}

/** The folder this script made, and never any other. */
function mailbox() {
  const lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    const properties = PropertiesService.getScriptProperties();
    const id = properties.getProperty('folder');
    if (id) {
      const folder = DriveApp.getFolderById(id);
      if (!folder.isTrashed()) return folder;
    }
    const folder = DriveApp.createFolder(FOLDER);
    properties.setProperty('folder', folder.getId());
    return folder;
  } finally {
    lock.releaseLock();
  }
}

function reply(content) {
  return ContentService.createTextOutput(JSON.stringify(content)).setMimeType(ContentService.MimeType.JSON);
}
