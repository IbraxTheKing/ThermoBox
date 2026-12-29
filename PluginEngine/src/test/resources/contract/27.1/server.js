// What PluginEngine 27.1 offers the plugins. NEVER CHANGE THIS FILE: it stands for every plugin
// written for 27.1 (see ServerPluginsTest, « the plugins of the earlier engines still work »).
const failed = [];
const check = (name, fn) => {
  try { if (fn() !== true) failed.push(name); } catch (e) { failed.push(name + ': ' + e.message); }
};
const throws = (fn, part) => { try { fn(); return false; } catch (e) { return e instanceof Error && e.message.includes(part); } };

thermobox.log.debug('debug'); thermobox.log.info('info', { a: 1 }); thermobox.log.warn('warn'); thermobox.log.error(new Error('error'));
console.log('log'); console.info('info'); console.debug('debug'); console.warn('warn'); console.error('error');

let ran = 0;
thermobox.tasks.every(5, 'named', () => { ran++; });
thermobox.tasks.every(60, () => { ran++; });
thermobox.onStop(() => { ran = -1; });

const echo = (req) => ({ method: req.method, path: req.path, name: req.params.name, q: req.query.q, body: req.body, user: req.user });
thermobox.routes.get('/echo/:name', echo);
thermobox.routes.post('/echo/:name', echo);
thermobox.routes.put('/echo/:name', echo);
thermobox.routes.delete('/echo/:name', echo);
thermobox.routes.get('/teapot', () => thermobox.reply(418, { error: 'teapot' }));

thermobox.routes.get('/checks', () => {
  check('plugin', () => thermobox.plugin.id === 'ax.ibr.contract' && thermobox.plugin.name === 'Contract 27.1' && thermobox.plugin.version === '1.0.0');
  check('settings.get', () => thermobox.settings.get('text') === 'hello' && thermobox.settings.get('count') === 3 && thermobox.settings.get('ratio') === 0.5 && thermobox.settings.get('on') === true);
  check('settings.all', () => Object.keys(thermobox.settings.all()).join() === 'text,count,ratio,on');
  check('rooms.list', () => { const r = thermobox.rooms.list(); return Array.isArray(r) && r.length === 1 && r[0].id === 3 && r[0].name === 'Salle 3' && r[0].kind === 'room' && r[0].parent === null && r[0].children.length === 0; });
  check('rooms.get', () => thermobox.rooms.get('3').name === 'Salle 3' && thermobox.rooms.get(4) === null);
  check('climate.current', () => { const c = thermobox.climate.current(3); return c.id === 3 && c.average === 20.5 && c.setpoint === 21 && c.setpointFrom === 1; });
  check('climate.history', () => { const h = thermobox.climate.history(3, '2026-01-01T00:00:00Z', new Date('2026-01-02T00:00:00Z')); return h.length === 1 && h[0].value === 19.5 && new Date(h[0].date).getTime() === Date.UTC(2026, 0, 1); });
  // Without their permission the functions are there, and say what is missing
  check('db.table', () => { const t = thermobox.db.table('x'); return ['insert', 'update', 'delete', 'find', 'findOne', 'count'].every((k) => typeof t[k] === 'function') && throws(() => t.count({}), 'storage'); });
  check('http', () => ['get', 'post', 'request'].every((k) => typeof thermobox.http[k] === 'function') && throws(() => thermobox.http.get('https://example.org/'), 'network'));
  check('late task', () => throws(() => thermobox.tasks.every(5, 'late', () => {}), 'starts'));
  // The language itself
  check('language', () => [1, [2, [3]]].flat(Infinity).length === 3 && ({ a: { b: 1 } })?.a?.b === 1 && 'aa'.replaceAll('a', 'b') === 'bb' && new Map([[1, 2]]).get(1) === 2 && [3, 1, 2].toSorted().join() === '1,2,3');
  check('intl', () => typeof new Date(0).toISOString() === 'string' && JSON.stringify({ d: new Date(0) }) === '{"d":"1970-01-01T00:00:00.000Z"}');
  check('closed', () => typeof Java === 'undefined' && typeof Polyglot === 'undefined' && typeof load === 'undefined');
  return failed;
});
