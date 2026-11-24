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
