'use strict';
// kdw0724/my-secrets 저장소의 data/<현재 저장소 이름>/ 경로와 읽기·쓰기 동기화되는 범용 데이터 모듈.
// 저장소 이름은 GitHub Pages 주소 경로(/owner.github.io/<repo>/...)에서 자동으로 추출한다.
// 인증은 설정 모달에 저장된 Personal Access Token(repo 권한 필요)을 사용한다.
window.Storage = (() => {
  const REPO = 'kdw0724/my-secrets';
  const SLUG = (location.pathname.match(/^\/([^/]+)\//) || [, 'app'])[1];
  const NS = location.pathname.replace(/[^/]*$/, '') + ':';
  const token = () => { try { return (localStorage.getItem('kdw_global_pat') || '').trim() || JSON.parse(localStorage.getItem(NS + 'settings') || '{}').token || ''; } catch { return ''; } };
  const b64enc = s => btoa(String.fromCharCode(...new TextEncoder().encode(s)));
  const b64dec = b => new TextDecoder().decode(Uint8Array.from(atob(b.replace(/\s/g, '')), c => c.charCodeAt(0)));

  async function call(file, opt = {}, tk = token()) {
    if (!tk) throw new Error('토큰이 없습니다 (설정 > Personal Access Token)');
    const res = await fetch(`https://api.github.com/repos/${REPO}/contents/data/${SLUG}/${file}`, {
      ...opt, cache: 'no-store',
      headers: { Accept: 'application/vnd.github+json', Authorization: `Bearer ${tk}`, ...(opt.headers || {}) }
    });
    if (!res.ok) throw new Error(`GitHub ${res.status}`);
    return res.json();
  }

  /** 읽기: data/<SLUG>/<file> → { data, sha } */
  async function read(file = 'data.json', tk) {
    const j = await call(file, {}, tk);
    return { data: JSON.parse(b64dec(j.content)), sha: j.sha };
  }

  /** 쓰기: 객체를 data/<SLUG>/<file>에 저장 (기존 파일이면 sha 자동 조회) */
  async function write(data, file = 'data.json', tk, message = 'sync from app') {
    let sha;
    try { sha = (await call(file, {}, tk)).sha; } catch (e) { if (!/404/.test(e.message)) throw e; }
    return call(file, { method: 'PUT', body: JSON.stringify({ message, content: b64enc(JSON.stringify(data, null, 2)), sha }) }, tk);
  }

  /** 병합 동기화: 원격을 읽어 로컬 값과 합친 뒤(로컬 우선) 달라졌을 때만 쓴다 */
  async function sync(local = {}, file = 'data.json', tk) {
    let remote = {};
    try { remote = (await read(file, tk)).data; } catch (e) { if (!/404/.test(e.message)) throw e; }
    const merged = { ...remote, ...local };
    if (JSON.stringify(merged) !== JSON.stringify(remote)) await write(merged, file, tk);
    return merged;
  }

  return { ready: true, repo: REPO, slug: SLUG, read, write, sync };
})();
