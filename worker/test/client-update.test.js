import { test } from 'node:test';
import assert from 'node:assert/strict';
import { clientUpdateManifest, clientUpdateManifestFromBucket, clientUpdateApk } from '../src/client-update.js';

const env = {
  POS_TOKEN: 'test-token',
  CLIENT_UPDATE_VERSION_CODE: '2',
  CLIENT_UPDATE_VERSION_NAME: '1.1.0',
  CLIENT_UPDATE_MIN_VERSION_CODE: '1',
  CLIENT_UPDATE_URL: 'https://downloads.example.test/hisab-1.1.0.apk',
  CLIENT_UPDATE_NOTES: 'Improves the shared-counter experience.',
};

test('client update manifest exposes only the allowlisted private-distribution fields', () => {
  assert.deepEqual(clientUpdateManifest(env), {
    schema_version: 1,
    latest_version_code: 2,
    latest_version_name: '1.1.0',
    minimum_version_code: 1,
    download_url: 'https://downloads.example.test/hisab-1.1.0.apk',
    release_notes: 'Improves the shared-counter experience.',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('missing update configuration safely disables update notices', () => {
  assert.deepEqual(clientUpdateManifest({}), {
    schema_version: 1,
    latest_version_code: 0,
    latest_version_name: '',
    minimum_version_code: 0,
    download_url: null,
    release_notes: '',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('unsafe or inconsistent update configuration is disabled', () => {
  assert.deepEqual(clientUpdateManifest({
    ...env,
    CLIENT_UPDATE_VERSION_CODE: '3.5',
    CLIENT_UPDATE_MIN_VERSION_CODE: '4',
    CLIENT_UPDATE_URL: 'http://downloads.example.test/hisab.apk',
  }), {
    schema_version: 1,
    latest_version_code: 0,
    latest_version_name: '',
    minimum_version_code: 0,
    download_url: null,
    release_notes: '',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('non-canonical version codes are disabled instead of being coerced', () => {
  assert.deepEqual(clientUpdateManifest({
    ...env,
    CLIENT_UPDATE_MIN_VERSION_CODE: '1.0',
  }), {
    schema_version: 1,
    latest_version_code: 0,
    latest_version_name: '',
    minimum_version_code: 0,
    download_url: null,
    release_notes: '',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('release notes are bounded before being returned to the app', () => {
  const manifest = clientUpdateManifest({
    ...env,
    CLIENT_UPDATE_NOTES: 'x'.repeat(3_000),
  });
  assert.equal(manifest.release_notes.length, 2_000);
});

test('bounded plain-text announcements work without an APK update', () => {
  assert.deepEqual(clientUpdateManifest({
    CLIENT_UPDATE_ANNOUNCEMENT_VERSION: '7',
    CLIENT_UPDATE_ANNOUNCEMENT_TITLE: 'Counter notice',
    CLIENT_UPDATE_ANNOUNCEMENT_MESSAGE: 'The catalogue refresh is planned for tonight.',
  }), {
    schema_version: 1,
    latest_version_code: 0,
    latest_version_name: '',
    minimum_version_code: 0,
    download_url: null,
    release_notes: '',
    announcement_version: 7,
    announcement_title: 'Counter notice',
    announcement_message: 'The catalogue refresh is planned for tonight.',
  });
});

test('non-canonical announcement versions are ignored instead of being coerced', () => {
  assert.deepEqual(clientUpdateManifest({
    ...env,
    CLIENT_UPDATE_ANNOUNCEMENT_VERSION: '1e3',
    CLIENT_UPDATE_ANNOUNCEMENT_TITLE: 'Counter notice',
    CLIENT_UPDATE_ANNOUNCEMENT_MESSAGE: 'The catalogue refresh is planned for tonight.',
  }), {
    schema_version: 1,
    latest_version_code: 2,
    latest_version_name: '1.1.0',
    minimum_version_code: 1,
    download_url: 'https://downloads.example.test/hisab-1.1.0.apk',
    release_notes: 'Improves the shared-counter experience.',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('download URLs with fragments are disabled', () => {
  assert.deepEqual(clientUpdateManifest({
    ...env,
    CLIENT_UPDATE_URL: `${env.CLIENT_UPDATE_URL}#download`,
  }), {
    schema_version: 1,
    latest_version_code: 0,
    latest_version_name: '',
    minimum_version_code: 0,
    download_url: null,
    release_notes: '',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('the update route requires the low-privilege till credential', async () => {
  const { default: worker } = await import('../src/index.js');
  const request = new Request('https://worker.test/client-update', {
    headers: { Authorization: 'Bearer test-token' },
  });
  const response = await worker.fetch(request, { ...env });

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), clientUpdateManifest(env));
});

test('the update route never becomes public', async () => {
  const { default: worker } = await import('../src/index.js');
  const response = await worker.fetch(
    new Request('https://worker.test/client-update'),
    { ...env },
  );

  assert.equal(response.status, 401);
});

test('R2 release pointer returns a same-origin, checksummed update URL', async () => {
  const env = {
    IMAGES: {
      async get(key) {
        if (key.endsWith('.json')) return { json: async () => ({
          latest_version_code: 18,
          latest_version_name: '1.2.0',
          minimum_version_code: 0,
          sha256: 'a'.repeat(64),
          release_notes: 'Faster stock search',
        }) };
        assert.equal(key, 'releases/18.apk');
        return { body: new ReadableStream(), size: 10 };
      },
    },
  };
  assert.deepEqual(await clientUpdateManifestFromBucket(env, 'https://api.hisab.example/client-update'), {
    schema_version: 1,
    latest_version_code: 18,
    latest_version_name: '1.2.0',
    minimum_version_code: 0,
    download_url: 'https://api.hisab.example/client-update/apk?version=18',
    sha256: 'a'.repeat(64),
    release_notes: 'Faster stock search',
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  });
});

test('APK endpoint streams a private R2 object without a public bucket URL', async () => {
  const response = await clientUpdateApk({ IMAGES: {
    async get(key) {
      assert.equal(key, 'releases/18.apk');
      return { body: new Response('signed apk bytes').body, size: 16 };
    },
  } }, 'https://worker.test/client-update/apk?version=18');
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('content-type'), 'application/vnd.android.package-archive');
  assert.equal(response.headers.get('cache-control'), 'private, no-store');
  assert.equal(await response.text(), 'signed apk bytes');
});

test('APK endpoint rejects an invalid version before looking in R2', async () => {
  let called = false;
  const response = await clientUpdateApk({ IMAGES: { async get() { called = true; } } },
    'https://worker.test/client-update/apk?version=../../latest');
  assert.equal(response.status, 404);
  assert.equal(called, false);
});

test('the APK download route requires the ordinary authenticated app credential', async () => {
  const { default: worker } = await import('../src/index.js');
  const r2 = { IMAGES: { async get(key) {
    assert.equal(key, 'releases/18.apk');
    return { body: new Response('apk').body, size: 3 };
  } } };
  const denied = await worker.fetch(new Request('https://worker.test/client-update/apk?version=18'), {
    ...env, ...r2,
  });
  assert.equal(denied.status, 401);
  const allowed = await worker.fetch(new Request('https://worker.test/client-update/apk?version=18', {
    headers: { Authorization: 'Bearer test-token' },
  }), { ...env, ...r2 });
  assert.equal(allowed.status, 200);
  assert.equal(await allowed.text(), 'apk');
});
