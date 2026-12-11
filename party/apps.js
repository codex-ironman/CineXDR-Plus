/**
 * SkyStream Dev, which these rooms served before: its apps are Flutter's, whose requests say "Dart/…" (dart:io) where
 * CineXDR's never do (OkHttp, Apple's). CineXDR may say x-app: cinexdr too. Free of Cloudflare, to be tested alone.
 */
export function notApp(request) {
  if (request.headers.get('x-app') === 'cinexdr') return false;
  return /^Dart\//i.test(request.headers.get('user-agent') || '');
}
