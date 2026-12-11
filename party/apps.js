/**
 * SkyStream Dev, which these rooms served before: its apps are Flutter's, whose requests say "Dart/…" (dart:io) where
 * StreamLah's never do (OkHttp, Apple's). StreamLah may say x-app: streamlah too. Free of Cloudflare, to be tested alone.
 */
export function notApp(request) {
  if (request.headers.get('x-app') === 'streamlah') return false;
  return /^Dart\//i.test(request.headers.get('user-agent') || '');
}
