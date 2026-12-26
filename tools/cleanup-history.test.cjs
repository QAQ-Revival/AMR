const test = require('node:test');
const assert = require('node:assert/strict');
const { cleanupHistory } = require('./cleanup-history.cjs');

const repository = 'owner/repo';
const releases = 'https://github.com/owner/repo/releases';
const release = id => ({ id, tag_name: 'v1.0.' + id, published_at: '2026-12-01T00:00:00Z', draft: false });

test('a partial release list falls back to the public tag without deleting history', async () => {
  const calls = [];
  const result = await cleanupHistory({
    repository, log() {},
    async request(route, { method = 'GET' } = {}) {
      calls.push([method, route]);
      if (route.endsWith('page=1')) return Array.from({ length: 100 }, (_, i) => release(i + 1));
      throw Error('rate limited');
    },
    async fetchPage(url, options) {
      assert.equal(url, releases + '/latest');
      assert.equal(options.method, 'HEAD');
      assert.equal(options.redirect, 'manual');
      assert.equal(options.headers, undefined);
      return new Response(null, { status: 302, headers: { location: '/owner/repo/releases/tag/v1.0.100' } });
    }
  });
  assert.deepEqual(calls, [1, 2].map(page => ['GET', '/repos/owner/repo/releases?per_page=100&page=' + page]));
  assert.deepEqual(result, { release: 'v1.0.100', run: null, releasesDeleted: 0, runsDeleted: 0, skipped: true });
});

test('a malformed API list and a foreign redirect cannot supply a release', async () => {
  await assert.rejects(cleanupHistory({
    repository, request: async () => ({}),
    fetchPage: async () => Response.redirect('https://example.org/owner/repo/releases/tag/v1.0.2')
  }), /Unexpected public release URL/);
});

test('a complete API list still cleans up by ID without requesting a page', async () => {
  const deleted = [];
  const result = await cleanupHistory({
    repository, log() {},
    async request(route, { method } = {}) {
      if (method === 'DELETE') return deleted.push(route);
      return route.includes('/releases?') ? [release(1), release(2)] : { workflow_runs: [] };
    },
    fetchPage: () => assert.fail('unexpected fallback')
  });
  assert.equal(result.release, 'v1.0.2');
  assert.deepEqual(deleted, ['/repos/owner/repo/releases/1']);
});
