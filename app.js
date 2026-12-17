'use strict';

const $ = id => document.getElementById(id);
const native = window.Android;
const VERSION = document.documentElement.dataset.version;
// github.io 주소는 저장소끼리 localStorage를 공유하므로 경로별로 분리
const NS = location.pathname.replace(/[^/]*$/, '') + ':';
const STORE = NS + 'settings';
const TRIED = NS + 'updateTried';

/* ---------- 공통 ---------- */
let toastTimer;
function toast(msg) {
  $('toast').textContent = msg;
  $('toast').classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => $('toast').classList.remove('show'), 2500);
}

const isObject = v => !!v && typeof v === 'object' && !Array.isArray(v);

async function copyText(text) {
  if (native) return native.setClipboard(text);
  await navigator.clipboard.writeText(text);
}

async function readClipboard() {
  return native ? native.getClipboard() : navigator.clipboard.readText();
}

async function saveFile(name, blob) {
  if (!native) {
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = name;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 10000);
    return;
  }
  const dataUrl = await new Promise((ok, fail) => {
    const r = new FileReader();
    r.onload = () => ok(r.result);
    r.onerror = () => fail(r.error);
    r.readAsDataURL(blob);
  });
  native.saveFile(name, blob.type || 'application/octet-stream', dataUrl.slice(dataUrl.indexOf(',') + 1));
}

async function notify(title, body) {
  if (native) return native.notify(title, body);
  if ('Notification' in window && await Notification.requestPermission() === 'granted') new Notification(title, { body });
}

/* ---------- 설정·암호키 ---------- */
const settings = { repo: '', token: '', secrets: {} };

function applySettings(data) {
  for (const k of ['repo', 'token']) if (typeof data[k] === 'string') settings[k] = data[k];
  if (isObject(data.secrets)) settings.secrets = data.secrets;
}
try { applySettings(JSON.parse(localStorage.getItem(STORE)) || {}); } catch { /* 손상된 저장값은 무시 */ }
// 도메인 공통 토큰(kdw_global_pat): 있으면 자동 로드, 앱 전용 키에만 있으면 공통 키로 복사
const GLOBAL_PAT = 'kdw_global_pat';
const PAT_RE = /(?:ghp_|github_pat_|gho_|ghu_|ghs_)[A-Za-z0-9_]{20,}/;
const cleanToken = v => { const m = String(v || '').match(PAT_RE); return m ? m[0] : String(v || '').trim().replace(/^["']|["']$/g, ''); };
// localStorage 전체에서 PAT(ghp_/github_pat_)를 자동 감지
function detectToken() {
  try {
    for (let i = 0; i < localStorage.length; i++) {
      const m = String(localStorage.getItem(localStorage.key(i)) || '').match(PAT_RE);
      if (m) return m[0];
    }
  } catch { /* 무시 */ }
  return '';
}
try {
  const g = cleanToken(localStorage.getItem(GLOBAL_PAT));
  if (g) settings.token = g;
  else {
    settings.token = cleanToken(settings.token) || detectToken();
    if (settings.token) localStorage.setItem(GLOBAL_PAT, settings.token);
  }
} catch { /* 저장소 접근 불가 시 무시 */ }

const saveSettings = () => {
  localStorage.setItem(STORE, JSON.stringify(settings));
  try { settings.token ? localStorage.setItem(GLOBAL_PAT, settings.token) : localStorage.removeItem(GLOBAL_PAT); } catch { /* 무시 */ }
};
const getSecret = name => settings.secrets[name];

function renderSettings() {
  $('repo').value = settings.repo;
  $('token').value = settings.token;
  $('secretList').replaceChildren(...Object.entries(settings.secrets).map(([name, value]) => {
    const row = document.createElement('div');
    const label = document.createElement('span');
    const input = document.createElement('input');
    const del = document.createElement('button');
    row.className = 'row';
    label.textContent = label.title = name;
    input.type = 'password';
    input.autocomplete = 'off';
    input.setAttribute('aria-label', name + ' 값');
    input.value = typeof value === 'string' ? value : JSON.stringify(value);
    input.onchange = () => {
      let next = input.value;
      if (typeof value !== 'string') try { next = JSON.parse(next); } catch { /* 문자열로 저장 */ }
      settings.secrets[name] = next;
      saveSettings();
    };
    del.textContent = '삭제';
    del.setAttribute('aria-label', name + ' 삭제');
    del.onclick = () => { delete settings.secrets[name]; saveSettings(); renderSettings(); };
    row.append(label, input, del);
    return row;
  }));
}

async function syncSecrets() {
  const m = settings.repo.trim().match(/^(?:https:\/\/github\.com\/)?([\w.-]+)\/([\w.-]+?)(?:\.git)?\/?$/);
  if (!m) throw new Error('저장소 주소를 확인하세요');
  settings.token = cleanToken(settings.token) || detectToken();
  if (!settings.token) throw new Error('토큰을 입력하세요');
  const get = async (path, accept) => {
    let res;
    try {
      res = await fetch(`https://api.github.com/repos/${m[1]}/${m[2]}${path}`, {
        cache: 'no-store', headers: { Authorization: 'Bearer ' + settings.token, Accept: accept }
      });
    } catch { throw new Error('GitHub에 연결할 수 없습니다'); }
    if (res.ok) return res.json().catch(() => { throw new Error('secrets.json 형식이 올바르지 않습니다'); });
    throw new Error({
      401: '토큰이 잘못되었거나 만료되었습니다',
      403: '토큰 권한이 없거나 요청 한도를 넘었습니다',
      404: path ? 'secrets.json이 없습니다' : '저장소가 없거나 토큰에 접근 권한이 없습니다'
    }[res.status] || 'GitHub 오류 ' + res.status);
  };
  if (!(await get('', 'application/vnd.github+json')).private) throw new Error('공개 저장소는 사용할 수 없습니다');
  const file = await get('/contents/secrets.json', 'application/vnd.github+json');
  let data;
  try {
    const bin = atob(String(file.content || '').replace(/\s/g, ''));
    data = JSON.parse(new TextDecoder('utf-8').decode(Uint8Array.from(bin, c => c.charCodeAt(0))));
  } catch { throw new Error('secrets.json 형식이 올바르지 않습니다'); }
  if (!isObject(data)) throw new Error('secrets.json은 JSON 객체여야 합니다');
  Object.assign(settings.secrets, data);
  saveSettings();
  renderSettings();
  window.dispatchEvent(new Event('secretschange'));
  return Object.keys(data).length;
}

$('repo').oninput = e => { settings.repo = e.target.value.trim(); saveSettings(); };
$('token').oninput = e => { settings.token = cleanToken(e.target.value); saveSettings(); };
async function runSync() {
  $('btnSync').disabled = true;
  try { toast(`${await syncSecrets()}개 항목을 동기화했습니다`); }
  catch (err) { toast(err.message); }
  finally { $('btnSync').disabled = false; }
}
$('syncForm').onsubmit = e => { e.preventDefault(); runSync(); };
$('btnSync').type = 'button';
$('btnSync').onclick = e => { e.preventDefault(); runSync(); };
$('secretForm').onsubmit = e => {
  e.preventDefault();
  settings.secrets[$('secretName').value.trim()] = $('secretValue').value;
  saveSettings();
  e.target.reset();
  renderSettings();
};
$('btnExport').onclick = async () => {
  try { await copyText(JSON.stringify(settings, null, 2)); toast('설정을 복사했습니다'); }
  catch { toast('클립보드에 복사할 수 없습니다'); }
};
$('btnImport').onclick = async () => {
  try {
    const text = $('importText').value.trim() || await readClipboard();
    const data = JSON.parse(text);
    if (!isObject(data) || !['repo', 'token', 'secrets'].some(k => k in data)) throw 0;
    applySettings(data);
    saveSettings();
    $('importText').value = '';
    renderSettings();
    window.dispatchEvent(new Event('secretschange'));
    toast('설정을 복구했습니다');
  } catch { toast('올바른 백업 JSON을 붙여넣으세요'); }
};

function currentRepo() {
  return (location.pathname.match(/^\/([^/]+)\//) || [, 'app'])[1];
}
let apkPoll;
$('btnBuildApk').onclick = async () => {
  if (!settings.token) { toast('토큰을 입력하세요'); return; }
  const repo = currentRepo();
  $('btnBuildApk').disabled = true;
  try {
    const res = await fetch(`https://api.github.com/repos/kdw0724/${repo}/actions/workflows/build.yml/dispatches`, {
      method: 'POST',
      headers: { Accept: 'application/vnd.github+json', Authorization: 'Bearer ' + settings.token },
      body: JSON.stringify({ ref: 'main' })
    });
    if (!res.ok) throw new Error(res.status === 404 ? '워크플로를 찾을 수 없습니다' : `GitHub 오류 ${res.status}`);
    $('apkBuildStatus').textContent = '⏳ 빌드 진행 중...';
    clearInterval(apkPoll);
    apkPoll = setInterval(async () => {
      try {
        const r = await fetch(`https://api.github.com/repos/kdw0724/${repo}/actions/runs?per_page=1`, {
          cache: 'no-store', headers: { Accept: 'application/vnd.github+json', Authorization: 'Bearer ' + settings.token }
        });
        const run = (await r.json()).workflow_runs?.[0];
        if (!run || run.status !== 'completed') return;
        clearInterval(apkPoll);
        $('apkBuildStatus').textContent = run.conclusion === 'success' ? '✅ 빌드 완료' : '❌ 빌드 실패';
      } catch { /* 다음 주기에 재시도 */ }
    }, 15000);
  } catch (err) {
    toast(err.message || 'APK 빌드를 시작할 수 없습니다');
  } finally {
    $('btnBuildApk').disabled = false;
  }
};
$('btnDownloadApk').onclick = async () => {
  $('btnDownloadApk').disabled = true;
  try {
    const res = await fetch(`https://api.github.com/repos/kdw0724/${currentRepo()}/releases/latest`, {
      cache: 'no-store', headers: { Accept: 'application/vnd.github+json' }
    });
    if (!res.ok) throw 0;
    const asset = (await res.json()).assets?.find(a => a.name.endsWith('.apk'));
    if (!asset) throw 0;
    const a = document.createElement('a');
    a.href = asset.browser_download_url;
    a.download = asset.name;
    document.body.appendChild(a);
    a.click();
    a.remove();
  } catch {
    toast('빌드된 APK가 없습니다. 먼저 빌드를 눌러주세요');
  } finally {
    $('btnDownloadApk').disabled = false;
  }
};

/* ---------- 화면 이동·뒤로가기 ---------- */
function renderRoute() {
  const open = history.state?.view === 'settings';
  if (open && $('settings').hidden) renderSettings();
  $('settings').hidden = !open;
}
window.addEventListener('popstate', renderRoute);
$('btnSettings').onclick = () => { history.pushState({ view: 'settings' }, ''); renderRoute(); };
$('btnSettingsClose').onclick = () => history.back();
$('settings').onclick = e => { if (e.target === $('settings')) history.back(); };
window.addEventListener('keydown', e => { if (e.key === 'Escape' && !$('settings').hidden) history.back(); });

/* ---------- 업데이트 ---------- */
async function checkUpdate(manual) {
  let latest;
  try {
    const res = await fetch('version.json?t=' + Date.now(), { cache: 'no-store' });
    if (!res.ok) throw 0;
    latest = String((await res.json()).version);
  } catch {
    if (manual) toast('업데이트를 확인할 수 없습니다');
    return;
  }
  // 원격 버전이 더 클 때만 갱신 (1.10 > 1.9)
  if (!(latest.localeCompare(VERSION, 'en', { numeric: true }) > 0)) {
    if (manual) toast(`최신 버전입니다 (v${VERSION})`);
    return;
  }
  // 배포 전파가 늦을 때 무한 새로고침 방지
  if (!manual && sessionStorage.getItem(TRIED) === latest) return;
  sessionStorage.setItem(TRIED, latest);
  native?.clearCache();
  await Promise.allSettled(['./', 'style.css', 'app.js', 'config.json'].map(f => fetch(f, { cache: 'reload' })));
  location.reload();
}
$('btnUpdate').textContent = `v${VERSION} 🔄`;
$('btnUpdate').onclick = () => checkUpdate(true);

/* ---------- 종료 ---------- */
$('btnClose').onclick = () => {
  if (native) return native.closeApp();
  window.close();
  setTimeout(() => toast('브라우저가 닫기를 막았습니다. 탭을 직접 닫아 주세요'), 300);
};

/* ---------- 오프라인 ---------- */
const renderOffline = () => { $('offline').hidden = navigator.onLine; };
window.addEventListener('online', renderOffline);
window.addEventListener('offline', renderOffline);
$('btnRetry').onclick = async () => {
  try { await fetch('version.json?t=' + Date.now(), { cache: 'no-store' }); $('offline').hidden = true; }
  catch { toast('아직 연결되지 않았습니다'); }
};

/* ---------- 확대·선택 방지 ---------- */
for (const type of ['gesturestart', 'dblclick']) document.addEventListener(type, e => e.preventDefault(), { passive: false });
document.addEventListener('dragstart', e => e.preventDefault());

/* ---------- 시작 ---------- */
fetch('config.json', { cache: 'no-cache' }).then(r => r.json()).catch(() => ({})).then(config => {
  const name = config.appName || decodeURIComponent(location.pathname.split('/').filter(p => p && !p.includes('.')).pop() || 'App');
  document.title = name;
});
renderRoute();
renderOffline();
checkUpdate(false);
if (!settings.repo) { settings.repo = 'https://github.com/kdw0724/my-secrets'; saveSettings(); }
if (settings.repo && settings.token) syncSecrets().catch(() => {});
