// People using the client at the same time, for check-small-server.sh: the overview, then a room and
// its curves. node small-load.mjs BASE SECONDS PEOPLE PAUSE_MS
const [base, seconds, people, pause] = [process.argv[2], +process.argv[3], +process.argv[4], +process.argv[5]];
const times = [];
let failed = 0;
const post = await fetch(`${base}/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: process.env.PASSWORD }) });
const { token } = await post.json();
if (!token) throw new Error(`login: HTTP ${post.status}`);
const headers = { Authorization: `Bearer ${token}`, Accept: 'application/json' };
const get = async (path) => {
  const t = performance.now();
  const r = await fetch(base + path, { headers }).catch(() => null);
  const body = r?.ok ? await r.json() : (failed++ || console.error(`${path}: HTTP ${r?.status} ${(await r?.text())?.slice(0, 200)}`), null);
  times.push(performance.now() - t);
  return body;
};
const ids = [];
(function walk(n) {
  if (Array.isArray(n)) return n.forEach(walk);
  if (!n || typeof n !== 'object') return;
  if (typeof n.id === 'number') ids.push(n.id);
  Object.values(n).forEach(walk);
})(await get('/hierarchy/tree'));
const iso = (t) => new Date(t).toISOString();
const end = Date.now() + seconds * 1000;
await Promise.all(Array.from({ length: people }, async () => {
  while (Date.now() < end) {
    const now = Date.now();
    await get('/hierarchy/tree');
    await get('/settings');
    await get(`/climate/averages?ids=${ids.slice(0, 24).join(',')}&start=${iso(now - 864e5)}&end=${iso(now)}&points=60`);
    await new Promise((r) => setTimeout(r, pause * Math.random() * 2));
    const id = ids[Math.floor(Math.random() * ids.length)];
    await get(`/hierarchy/elements/${id}`);
    await get(`/climate/${id}/history?start=${iso(now - 7 * 864e5)}&end=${iso(now)}&points=1000`);
    await new Promise((r) => setTimeout(r, pause * Math.random() * 2));
  }
}));
times.sort((a, b) => a - b);
const at = (p) => Math.round(times[Math.floor(times.length * p)] ?? 0);
console.log(`${Math.round(times.length / seconds)} req/s | median ${at(0.5)} ms | p95 ${at(0.95)} ms | failed ${failed}`);
process.exit(failed > times.length * 0.001 ? 1 : 0);
