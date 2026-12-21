// Production build. The API is served from the same origin or behind a reverse proxy
// at /api/v1. Never put secrets here: everything in this file ships to the browser.
export const environment = {
  production: true,
  apiBaseUrl: '/api/v1',
};
