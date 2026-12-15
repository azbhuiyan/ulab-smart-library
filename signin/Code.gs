/**
 * ULAB Smart Library — sign-in service (Google Apps Script, runs inside the library's own Google Sheet).
 *
 * Sheet "Users"    : one row per user. Email | Password (do not edit) | Status | Must change | Created | Last login | Logins | Note
 *   - Status "blocked"           -> that user cannot sign in (write "active" to allow again)
 *   - clear the Password cell    -> that user's password goes back to the default (123456) and they are signed out
 * Sheet "Settings" : ALLOW_ANY_ULAB_EMAIL  YES = any …@ulab.edu.bd address can sign in the first time with the default password
 *                                          NO  = only the e-mail addresses listed in the Users sheet can sign in
 * Passwords are never stored as text: only a salted SHA-256 fingerprint is kept.
 */
const DEFAULT_PASSWORD = '123456';
const EMAIL_RE = /^[a-z0-9._%+-]+@ulab\.edu\.bd$/;

function sheet_(name, header) {
  const ss = SpreadsheetApp.getActive();
  let sh = ss.getSheetByName(name);
  if (!sh) { sh = ss.insertSheet(name); sh.appendRow(header); sh.setFrozenRows(1); sh.getRange(1, 1, 1, header.length).setFontWeight('bold'); }
  return sh;
}
function users_() { return sheet_('Users', ['Email', 'Password (do not edit)', 'Status', 'Must change', 'Created', 'Last login', 'Logins', 'Note']); }
function settings_() {
  const sh = sheet_('Settings', ['Setting', 'Value', 'Meaning']);
  if (sh.getLastRow() < 2) sh.appendRow(['ALLOW_ANY_ULAB_EMAIL', 'YES', 'YES = any …@ulab.edu.bd address can sign in the first time with the default password. NO = only addresses listed in the Users sheet.']);
  return sh;
}
function setting_(key) {
  const v = settings_().getDataRange().getValues();
  for (let i = 1; i < v.length; i++) if (String(v[i][0]).trim() === key) return String(v[i][1]).trim().toUpperCase();
  return '';
}
function secret_() {
  const p = PropertiesService.getScriptProperties();
  let s = p.getProperty('SECRET');
  if (!s) { s = Utilities.getUuid() + Utilities.getUuid(); p.setProperty('SECRET', s); }
  return s;
}
function hex_(bytes) { return bytes.map(function (b) { return ('0' + ((b + 256) % 256).toString(16)).slice(-2); }).join(''); }
function hash_(email, pw) { return hex_(Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, secret_() + '|' + email + '|' + pw, Utilities.Charset.UTF_8)); }
function token_(email, ph) { return Utilities.base64EncodeWebSafe(Utilities.computeHmacSha256Signature(email + '|' + ph, secret_())); }
function find_(email) {
  const sh = users_(), v = sh.getDataRange().getValues();
  for (let i = 1; i < v.length; i++) if (String(v[i][0]).trim().toLowerCase() === email) return { sh: sh, row: i + 1, v: v[i] };
  return null;
}
function out_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }
function isBlocked_(u) { return String(u.v[2]).trim().toLowerCase() === 'blocked'; }
function passOk_(u, email, pw) { const ph = String(u.v[1] || ''); return ph ? hash_(email, String(pw || '')) === ph : String(pw || '') === DEFAULT_PASSWORD; }

/** run this once from the editor (Run ▸ setup) to create the two sheets */
function setup() { users_(); settings_(); secret_(); }

function doGet() { return out_({ ok: true, service: 'ULAB Smart Library sign-in' }); }

function doPost(e) {
  let q = {};
  try { q = JSON.parse((e && e.postData && e.postData.contents) || '{}'); } catch (x) { return out_({ ok: false, error: 'bad_request' }); }
  const email = String(q.email || '').trim().toLowerCase();
  if (!EMAIL_RE.test(email)) return out_({ ok: false, error: 'bad_email' });
  const cache = CacheService.getScriptCache(), ck = 'fail_' + email, fails = Number(cache.get(ck) || 0);
  if (q.action !== 'check' && fails >= 10) return out_({ ok: false, error: 'locked' });
  const lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    let u = find_(email);

    if (q.action === 'login') {
      if (!u) {
        if (setting_('ALLOW_ANY_ULAB_EMAIL') === 'NO') return out_({ ok: false, error: 'not_allowed' });
        users_().appendRow([email, '', 'active', 'yes', new Date(), '', 0, '']);
        u = find_(email);
      }
      if (isBlocked_(u)) return out_({ ok: false, error: 'blocked' });
      if (!passOk_(u, email, q.password)) { cache.put(ck, String(fails + 1), 900); return out_({ ok: false, error: 'wrong' }); }
      cache.remove(ck);
      u.sh.getRange(u.row, 6, 1, 2).setValues([[new Date(), Number(u.v[6] || 0) + 1]]);
      const ph = String(u.v[1] || '');
      if (!ph) u.sh.getRange(u.row, 4).setValue('yes');
      return out_({ ok: true, token: token_(email, ph), mustChange: !ph });
    }

    if (q.action === 'check') {
      if (!u) return out_({ ok: false, error: 'expired' });
      if (isBlocked_(u)) return out_({ ok: false, error: 'blocked' });
      const good = String(q.token || '') === token_(email, String(u.v[1] || ''));
      return out_({ ok: good, error: good ? '' : 'expired' });
    }

    if (q.action === 'change') {
      if (!u) return out_({ ok: false, error: 'wrong' });
      if (isBlocked_(u)) return out_({ ok: false, error: 'blocked' });
      if (!passOk_(u, email, q.old)) { cache.put(ck, String(fails + 1), 900); return out_({ ok: false, error: 'wrong' }); }
      const np = String(q.password || '');
      if (np.length < 6 || np === DEFAULT_PASSWORD) return out_({ ok: false, error: 'weak' });
      const nh = hash_(email, np);
      u.sh.getRange(u.row, 2).setValue(nh);
      u.sh.getRange(u.row, 4).setValue('no');
      return out_({ ok: true, token: token_(email, nh) });
    }

    return out_({ ok: false, error: 'bad_request' });
  } finally {
    lock.releaseLock();
  }
}
