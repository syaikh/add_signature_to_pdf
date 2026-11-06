const API_BASE = '/api';

// Hanya untuk mode lama (API_KEY tanpa login). Disimpan di sessionStorage
// agar otomatis hilang saat tab browser ditutup — bukan pernah dari server.
const API_KEY_STORAGE = 'pdfsigner_api_key';
let apiKeyCache;

export class AuthError extends Error {
  constructor(message = 'Sesi berakhir, silakan login kembali') {
    super(message);
    this.name = 'AuthError';
  }
}

function getApiKey() {
  if (apiKeyCache === undefined) {
    apiKeyCache = sessionStorage.getItem(API_KEY_STORAGE);
  }
  return apiKeyCache;
}

function setApiKey(key) {
  apiKeyCache = key;
  if (key) {
    sessionStorage.setItem(API_KEY_STORAGE, key);
  } else {
    sessionStorage.removeItem(API_KEY_STORAGE);
  }
}

async function parseDetail(res) {
  try {
    const data = await res.json();
    return typeof data.detail === 'string' ? data.detail : null;
  } catch {
    return null;
  }
}

async function request(url, options = {}) {
  const headers = { ...options.headers };
  const apiKey = getApiKey();
  if (apiKey) headers['X-API-Key'] = apiKey;

  const res = await fetch(`${API_BASE}${url}`, {
    credentials: 'same-origin',
    ...options,
    headers,
  });

  if (res.status === 401) {
    throw new AuthError();
  }
  if (!res.ok) {
    const detail = await parseDetail(res);
    const err = new Error(detail || `HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  return res;
}

/** Status sesi; tidak pernah melempar — layar login butuh hasil ini. */
export async function getSession() {
  const fallback = {
    authenticated: false,
    login_enabled: false,
    auth_required: false,
    username: null,
  };
  try {
    const headers = {};
    const apiKey = getApiKey();
    if (apiKey) headers['X-API-Key'] = apiKey;
    const res = await fetch(`${API_BASE}/session`, {
      credentials: 'same-origin',
      headers,
    });
    if (!res.ok) return fallback;
    const data = await res.json();
    if (data.authenticated && data.via === 'none' && apiKey) {
      setApiKey(null); // kunci lama sudah tidak diperlukan
    }
    return { ...fallback, ...data };
  } catch {
    return { ...fallback, unreachable: true };
  }
}

export async function login(username, password) {
  const res = await fetch(`${API_BASE}/login`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password }),
  });
  if (!res.ok) {
    const detail = await parseDetail(res);
    const err = new Error(detail || 'Login gagal');
    err.status = res.status;
    throw err;
  }
  const data = await res.json();
  if (data.mode === 'api_key') {
    setApiKey(password);
  } else {
    setApiKey(null);
  }
  return data;
}

export async function logout() {
  try {
    await fetch(`${API_BASE}/logout`, {
      method: 'POST',
      credentials: 'same-origin',
    });
  } catch {
    // kuki tetap dibersihkan secara lokal di bawah
  }
  setApiKey(null);
}

export async function signSingle(pdf, signature, name) {
  const form = new FormData();
  form.append('pdf', pdf);
  form.append('signature_image', signature);
  form.append('signer_name', name);

  const res = await request('/sign', { method: 'POST', body: form });
  const blob = await res.blob();
  const disposition = res.headers.get('Content-Disposition') || '';
  const match = disposition.match(/filename="?(.+?)"?$/);
  const filename = match ? match[1] : 'signed.pdf';

  downloadBlob(blob, filename);
}

export async function signBulk(pdfs, signature, name) {
  const form = new FormData();
  for (const pdf of pdfs) {
    form.append('pdfs', pdf);
  }
  form.append('signature_image', signature);
  form.append('signer_name', name);

  const res = await request('/bulk/sign', { method: 'POST', body: form });
  return res.json();
}

export async function getBulkStatus(taskId) {
  const res = await request(`/bulk/tasks/${taskId}/status`);
  return res.json();
}

export async function downloadBulk(taskId) {
  const res = await request(`/bulk/tasks/${taskId}/download`);
  const blob = await res.blob();
  downloadBlob(blob, 'signed_pdfs.zip');
}

export async function detectPlaceholders(pdf, name) {
  const form = new FormData();
  form.append('pdf', pdf);
  form.append('signer_name', name);

  const res = await request('/preview/detect', { method: 'POST', body: form });
  return res.json();
}

export async function confirmAndSign(pdf, signature, name) {
  const form = new FormData();
  form.append('pdf', pdf);
  form.append('signature_image', signature);
  form.append('signer_name', name);

  const res = await request('/preview/confirm', { method: 'POST', body: form });
  const blob = await res.blob();
  const disposition = res.headers.get('Content-Disposition') || '';
  const match = disposition.match(/filename="?(.+?)"?$/);
  const filename = match ? match[1] : 'signed.pdf';

  downloadBlob(blob, filename);
}

function downloadBlob(blob, filename) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}
