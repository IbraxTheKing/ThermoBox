// The `thermobox` object of the server plugins (ThermoBox server, AGPL-3.0).
// Evaluated before the plugin's code; it receives the bridge to the server (one method,
// call(op, json) → json) and the plugin's id, and answers the dispatcher the server calls for the
// tasks, the routes and the stop. The bridge stays in this closure: the plugin's code never sees it,
// and the server checks every call anyway.
(function (bridge, infoJson) {
  'use strict';
  const info = Object.freeze(JSON.parse(infoJson));

  // What the JavaScript engine offers besides the language: nothing a plugin needs.
  for (const name of ['load', 'loadWithNewGlobal', 'print', 'printErr', 'quit', 'read', 'readbuffer', 'readline', 'Graal', 'Polyglot', 'Java', 'Packages', 'java', 'javax', 'com', 'org', 'edu', 'net', 'console']) {
    try { delete globalThis[name]; } catch (e) { /* not there */ }
  }

  const call = (op, args) => {
    const r = JSON.parse(bridge.call(op, JSON.stringify(args === undefined ? null : args)));
    if (r.error !== undefined) throw new Error(r.error);
    return r.ok;
  };

  const text = (v) => {
    if (typeof v === 'string') return v;
    if (v instanceof Error) return v.stack || String(v);
    try { return JSON.stringify(v); } catch (e) { return String(v); }
  };
  const logger = (level) => (...parts) => call('log', { level, text: parts.map(text).join(' ') });
  const log = Object.freeze({ debug: logger('debug'), info: logger('info'), warn: logger('warn'), error: logger('error') });
  globalThis.console = Object.freeze({ log: log.info, info: log.info, debug: log.debug, warn: log.warn, error: log.error });

  // { room: 5, at: { gte: date, lt: date }, kind: ['a', 'b'] } → [{ column, op, value }]
  const OPS = ['eq', 'ne', 'lt', 'lte', 'gt', 'gte', 'in', 'like'];
  const value = (v) => (v instanceof Date ? v.toISOString() : v);
  const conditions = (where) => {
    const out = [];
    for (const [column, v] of Object.entries(where || {})) {
      if (Array.isArray(v)) out.push({ column, op: 'in', value: v.map(value) });
      else if (v !== null && typeof v === 'object' && !(v instanceof Date)) {
        for (const [op, x] of Object.entries(v)) {
          if (!OPS.includes(op)) throw new Error('Unknown operator ' + op + ': ' + OPS.join(', '));
          out.push({ column, op, value: Array.isArray(x) ? x.map(value) : value(x) });
        }
      } else out.push({ column, op: 'eq', value: value(v) });
    }
    return out;
  };
  const row = (r) => {
    const out = {};
    for (const [k, v] of Object.entries(r || {})) out[k] = value(v);
    return out;
  };

  const table = (name) => Object.freeze({
    insert: (r) => call('tables.insert', { table: name, row: row(r) }),
    update: (where, values) => call('tables.update', { table: name, where: conditions(where), values: row(values) }),
    delete: (where) => call('tables.delete', { table: name, where: conditions(where) }),
    find: (where, options) => call('tables.find', Object.assign({ table: name, where: conditions(where) }, options || {})),
    findOne: (where, options) => call('tables.find', Object.assign({ table: name, where: conditions(where) }, options || {}, { limit: 1 }))[0] || null,
    count: (where) => call('tables.count', { table: name, where: conditions(where) }),
  });

  const response = (r) => Object.freeze({
    status: r.status, headers: r.headers, body: r.body,
    ok: r.status >= 200 && r.status < 300,
    json: () => JSON.parse(r.body),
  });
  const request = (method, url, options) => {
    const o = options || {};
    let body = o.body;
    const headers = Object.assign({}, o.headers || {});
    if (body !== undefined && body !== null && typeof body !== 'string') {
      body = JSON.stringify(body);
      if (!Object.keys(headers).some((h) => h.toLowerCase() === 'content-type')) headers['Content-Type'] = 'application/json';
    }
    return response(call('http.request', { method, url: String(url), headers, body: body === undefined ? null : body }));
  };

  const tasks = new Map();
  const routes = [];
  const stops = [];

  const route = (method) => (path, handler) => {
    if (typeof handler !== 'function') throw new Error('A route needs a function');
    call('routes.add', { method, path });
    const parts = path.split('/').filter((p) => p);
    routes.push({ method, parts, handler });
  };
  const match = (method, path) => {
    const parts = path.split('/').filter((p) => p);
    for (const r of routes) {
      if (r.method !== method || r.parts.length !== parts.length) continue;
      const params = {};
      let ok = true;
      for (let i = 0; i < parts.length && ok; i++) {
        if (r.parts[i].startsWith(':')) params[r.parts[i].slice(1)] = decodeURIComponent(parts[i]);
        else ok = r.parts[i] === parts[i];
      }
      if (ok) return { handler: r.handler, params };
    }
    return null;
  };

  const REPLY = Symbol('reply');

  const thermobox = Object.freeze({
    plugin: info,
    log,
    settings: Object.freeze({ get: (key) => call('settings.get', { key }), all: () => call('settings.all') }),
    db: Object.freeze({ table }),
    rooms: Object.freeze({
      list: () => call('rooms.list'),
      get: (id) => call('rooms.list').find((r) => r.id === Number(id)) || null,
    }),
    climate: Object.freeze({
      current: (id) => call('climate.current', { id: Number(id) }),
      history: (id, from, to) => call('climate.history', { id: Number(id), from: new Date(from).toISOString(), to: new Date(to).toISOString() }),
    }),
    http: Object.freeze({
      get: (url, options) => request('GET', url, options),
      post: (url, body, options) => request('POST', url, Object.assign({}, options || {}, { body })),
      request: (options) => request((options && options.method) || 'GET', options && options.url, options),
    }),
    tasks: Object.freeze({
      every: (minutes, name, fn) => {
        if (typeof name === 'function') { fn = name; name = 'task' + (tasks.size + 1); }
        if (typeof fn !== 'function') throw new Error('A task needs a function');
        call('tasks.every', { minutes, name });
        tasks.set(name, fn);
      },
    }),
    routes: Object.freeze({ get: route('GET'), post: route('POST'), put: route('PUT'), delete: route('DELETE') }),
    /** A reply with another status than 200: return thermobox.reply(404, { error: '…' }). */
    reply: (status, body) => ({ [REPLY]: true, status, body }),
    onStop: (fn) => { if (typeof fn === 'function') stops.push(fn); },
  });
  Object.defineProperty(globalThis, 'thermobox', { value: thermobox, writable: false, configurable: false, enumerable: false });

  // Called by the server: (kind, name, payload JSON) → JSON
  return function dispatch(kind, name, payloadJson) {
    if (kind === 'task') {
      const fn = tasks.get(name);
      if (!fn) throw new Error('Unknown task ' + name);
      fn();
      return null;
    }
    if (kind === 'route') {
      const request = JSON.parse(payloadJson);
      const found = match(request.method, request.path);
      if (!found) return JSON.stringify({ status: 404, body: { error: 'No route ' + request.method + ' ' + request.path } });
      request.params = found.params;
      const out = found.handler(request);
      if (out && typeof out.then === 'function') throw new Error('A route answers at once (no Promise)');
      if (out && out[REPLY]) return JSON.stringify({ status: out.status, body: out.body === undefined ? null : out.body });
      return JSON.stringify({ status: 200, body: out === undefined ? null : out });
    }
    if (kind === 'stop') {
      for (const fn of stops) { try { fn(); } catch (e) { log.warn('onStop: ' + text(e)); } }
      return null;
    }
    throw new Error('Unknown dispatch ' + kind);
  };
})
