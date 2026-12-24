// Cloudflare Pages Function: forwards https://familycamp.in/api/* to the Spring Boot backend unchanged, so the
// Angular app keeps calling relative /api/v1 URLs (same origin: no CORS, admin session + XSRF cookies work as in dev).
//
// Pages environment variables (Settings -> Variables and Secrets):
//   API_PROXY_SECRET  (secret, required in production) - same value as the backend's API_PROXY_SECRET. Lets the
//                     backend trust the visitor IP sent below, so per-IP rate limits and audit IPs stay per visitor.
//   API_ORIGIN        (optional) - backend origin; defaults to https://api.familycamp.in. Used for local testing.
// Nothing else belongs here: backend, database and Razorpay secrets stay on the backend PC.

const DEFAULT_API_ORIGIN = 'https://api.familycamp.in';
const VISITOR_IP_HEADER = 'X-Visitor-IP';
const PROXY_SECRET_HEADER = 'X-Proxy-Secret';

export async function onRequest({ request, env }) {
  const origin = (env.API_ORIGIN || DEFAULT_API_ORIGIN).replace(/\/+$/, '');
  const url = new URL(request.url);

  const headers = new Headers(request.headers);
  headers.delete('Host');
  // A browser must never be able to choose the IP the backend records.
  headers.delete(VISITOR_IP_HEADER);
  headers.delete(PROXY_SECRET_HEADER);
  const visitorIp = request.headers.get('CF-Connecting-IP');
  if (env.API_PROXY_SECRET && visitorIp) {
    headers.set(VISITOR_IP_HEADER, visitorIp);
    headers.set(PROXY_SECRET_HEADER, env.API_PROXY_SECRET);
  }

  const hasBody = request.method !== 'GET' && request.method !== 'HEAD';
  let response;
  try {
    response = await fetch(origin + url.pathname + url.search, {
      method: request.method,
      headers,
      body: hasBody ? request.body : undefined,
      redirect: 'manual',
    });
  } catch {
    return unavailable();
  }
  // 520-530 are Cloudflare's own "origin unreachable" pages (PC off, tunnel down): the app shows its
  // "temporarily unavailable" message for a bare 503. Real backend responses pass through untouched.
  if (response.status >= 520 && response.status <= 530) {
    return unavailable();
  }
  return response;
}

function unavailable() {
  return new Response(null, { status: 503, headers: { 'Cache-Control': 'no-store' } });
}
