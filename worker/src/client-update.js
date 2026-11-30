const MAX_VERSION_NAME_LENGTH = 64;
const MAX_RELEASE_NOTES_LENGTH = 2_000;
const MAX_ANNOUNCEMENT_TITLE_LENGTH = 80;
const MAX_ANNOUNCEMENT_MESSAGE_LENGTH = 500;

function configuredVersionCode(value) {
  const text = String(value ?? '').trim();
  if (!text) return 0;
  if (!/^(?:0|[1-9]\d*)$/.test(text)) return null;
  const parsed = Number(text);
  return Number.isSafeInteger(parsed) ? parsed : null;
}

function boundedText(value, maxLength) {
  return String(value ?? '').trim().slice(0, maxLength);
}

function httpsUrl(value) {
  const text = boundedText(value, 2_048);
  if (!text) return null;
  try {
    const url = new URL(text);
    if (url.protocol !== 'https:' || url.username || url.password || url.hash) return null;
    return url.toString();
  } catch {
    return null;
  }
}

/**
 * Deployment-owned metadata for private signed APK distribution.
 *
 * This response is deliberately not a code loader: it contains no executable
 * resource, API origin, token, permission, tax, ledger or synchronization rule.
 */
export function clientUpdateManifest(env) {
  const latestVersionCode = configuredVersionCode(env.CLIENT_UPDATE_VERSION_CODE);
  const minimumVersionCode = configuredVersionCode(env.CLIENT_UPDATE_MIN_VERSION_CODE);
  const latestVersionName = boundedText(env.CLIENT_UPDATE_VERSION_NAME, MAX_VERSION_NAME_LENGTH);
  const downloadUrl = httpsUrl(env.CLIENT_UPDATE_URL);
  const announcementVersion = configuredVersionCode(env.CLIENT_UPDATE_ANNOUNCEMENT_VERSION);
  const announcementTitle = boundedText(
    env.CLIENT_UPDATE_ANNOUNCEMENT_TITLE,
    MAX_ANNOUNCEMENT_TITLE_LENGTH,
  );
  const announcementMessage = boundedText(
    env.CLIENT_UPDATE_ANNOUNCEMENT_MESSAGE,
    MAX_ANNOUNCEMENT_MESSAGE_LENGTH,
  );
  const announcementEnabled = announcementVersion > 0 && announcementTitle && announcementMessage;
  const announcement = {
    announcement_version: announcementEnabled ? announcementVersion : 0,
    announcement_title: announcementEnabled ? announcementTitle : '',
    announcement_message: announcementEnabled ? announcementMessage : '',
  };

  if (
    latestVersionCode === null ||
    minimumVersionCode === null ||
    latestVersionCode === 0 ||
    !latestVersionName ||
    !downloadUrl ||
    minimumVersionCode > latestVersionCode
  ) {
    return {
      schema_version: 1,
      latest_version_code: 0,
      latest_version_name: '',
      minimum_version_code: 0,
      download_url: null,
      release_notes: '',
      ...announcement,
    };
  }

  return {
    schema_version: 1,
    latest_version_code: latestVersionCode,
    latest_version_name: latestVersionName,
    minimum_version_code: minimumVersionCode,
    download_url: downloadUrl,
    release_notes: boundedText(env.CLIENT_UPDATE_NOTES, MAX_RELEASE_NOTES_LENGTH),
    ...announcement,
  };
}

/**
 * Read the CI-published release pointer from private R2. The Worker only
 * exposes this metadata and streams the APK after normal app authentication.
 */
export async function clientUpdateManifestFromBucket(env, requestUrl) {
  const object = await env.IMAGES?.get?.('releases/latest.json');
  if (!object) return clientUpdateManifest(env);

  let release;
  try {
    release = await object.json();
  } catch {
    return clientUpdateManifest({});
  }
  if (!release || typeof release !== 'object' || Array.isArray(release)) {
    return clientUpdateManifest({});
  }
  const latestVersionCode = configuredVersionCode(release.latest_version_code);
  const minimumVersionCode = configuredVersionCode(release.minimum_version_code ?? 0);
  const latestVersionName = boundedText(release.latest_version_name, MAX_VERSION_NAME_LENGTH);
  const sha256 = boundedText(release.sha256, 64).toLowerCase();
  if (
    !latestVersionCode || minimumVersionCode === null ||
    minimumVersionCode > latestVersionCode || !latestVersionName ||
    !/^[a-f0-9]{64}$/.test(sha256)
  ) return clientUpdateManifest({});
  const apkKey = `releases/${latestVersionCode}.apk`;
  const apk = await env.IMAGES?.get?.(apkKey);
  if (!apk) return clientUpdateManifest({});

  return {
    schema_version: 1,
    latest_version_code: latestVersionCode,
    latest_version_name: latestVersionName,
    minimum_version_code: minimumVersionCode,
    download_url: new URL(`/client-update/apk?version=${latestVersionCode}`, requestUrl).toString(),
    sha256,
    release_notes: boundedText(release.release_notes, MAX_RELEASE_NOTES_LENGTH),
    announcement_version: 0,
    announcement_title: '',
    announcement_message: '',
  };
}

export async function clientUpdateApk(env, url) {
  const versionCode = configuredVersionCode(new URL(url).searchParams.get('version'));
  if (!versionCode) return new Response(JSON.stringify({ error: 'update not available' }), {
    status: 404,
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
  });
  const object = await env.IMAGES?.get?.(`releases/${versionCode}.apk`);
  if (!object) return new Response(JSON.stringify({ error: 'update not available' }), {
    status: 404,
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
  });
  return new Response(object.body, {
    headers: {
      'Content-Type': 'application/vnd.android.package-archive',
      'Content-Length': String(object.size),
      'Content-Disposition': 'attachment; filename="hisab-update.apk"',
      'Cache-Control': 'private, no-store',
    },
  });
}

function updatePublisherAuthorized(request, env) {
  const configured = String(env.OTA_PUBLISH_TOKEN ?? '');
  const supplied = (request.headers.get('Authorization') ?? '').replace(/^Bearer\s+/i, '');
  if (!configured || configured.length !== supplied.length) return false;
  let difference = 0;
  for (let i = 0; i < configured.length; i++) {
    difference |= configured.charCodeAt(i) ^ supplied.charCodeAt(i);
  }
  return difference === 0;
}

async function advanceReleasePointer(bucket, release) {
  const key = 'releases/latest.json';
  for (let attempt = 0; attempt < 5; attempt++) {
    const current = await bucket.get(key);
    if (current) {
      let currentCode = 0;
      try {
        currentCode = configuredVersionCode((await current.json())?.latest_version_code) ?? 0;
      } catch {
        currentCode = 0;
      }
      if (currentCode >= release.latest_version_code) return currentCode;
    }

    const onlyIf = current
      ? { etagMatches: current.etag }
      : { etagDoesNotMatch: '*' };
    const written = await bucket.put(key, JSON.stringify(release), {
      onlyIf,
      httpMetadata: { contentType: 'application/json; charset=utf-8', cacheControl: 'no-store' },
    });
    if (written) return release.latest_version_code;
  }
  throw new Error('release pointer changed too often; retry publishing');
}

/**
 * Publish a signed APK from CI. The versioned object is a first-writer-wins
 * lock: both CI providers may build the same tag, but only one can create it.
 */
export async function publishClientUpdate(request, env) {
  if (!updatePublisherAuthorized(request, env)) {
    return new Response(JSON.stringify({ error: 'unauthorized' }), {
      status: 401,
      headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
    });
  }
  const bucket = env.IMAGES;
  if (!bucket?.put || !bucket?.get) {
    return new Response(JSON.stringify({ error: 'update storage is unavailable' }), {
      status: 503,
      headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
    });
  }

  const versionCode = configuredVersionCode(request.headers.get('X-Hisab-Version-Code'));
  const versionName = boundedText(request.headers.get('X-Hisab-Version-Name'), MAX_VERSION_NAME_LENGTH);
  const sha256 = boundedText(request.headers.get('X-Hisab-SHA256'), 64).toLowerCase();
  const source = request.headers.get('X-Hisab-Release-Source');
  const length = Number(request.headers.get('Content-Length'));
  if (
    !versionCode || !versionName || !/^[a-f0-9]{64}$/.test(sha256) ||
    !['github-actions', 'codemagic'].includes(source) ||
    !Number.isSafeInteger(length) || length < 1 || length > 200 * 1024 * 1024 || !request.body ||
    !/^application\/vnd\.android\.package-archive(?:\s*;|$)/i.test(request.headers.get('Content-Type') ?? '')
  ) {
    return new Response(JSON.stringify({ error: 'invalid release upload metadata' }), {
      status: 400,
      headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
    });
  }

  const key = `releases/${versionCode}.apk`;
  const stored = await bucket.put(key, request.body, {
    onlyIf: { etagDoesNotMatch: '*' },
    httpMetadata: {
      contentType: 'application/vnd.android.package-archive',
      contentDisposition: 'attachment; filename="hisab-update.apk"',
      cacheControl: 'private, no-store',
    },
    customMetadata: {
      version_code: String(versionCode),
      version_name: versionName,
      sha256,
      publisher: source,
    },
  });

  const apk = stored ?? await bucket.head(key);
  const winner = apk?.customMetadata ?? {};
  if (!apk || winner.version_name !== versionName || !/^[a-f0-9]{64}$/.test(winner.sha256 ?? '')) {
    return new Response(JSON.stringify({ error: 'release version already exists with different metadata' }), {
      status: 409,
      headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
    });
  }

  const release = {
    latest_version_code: versionCode,
    latest_version_name: versionName,
    minimum_version_code: 0,
    sha256: winner.sha256,
    release_notes: '',
  };
  const latestVersionCode = await advanceReleasePointer(bucket, release);
  return new Response(JSON.stringify({
    uploaded: Boolean(stored),
    publisher: winner.publisher ?? 'existing',
    latest_version_code: latestVersionCode,
  }), {
    status: 200,
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
  });
}
