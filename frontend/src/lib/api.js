const API_BASE = '/api';

async function request(url, options = {}) {
  const res = await fetch(`${API_BASE}${url}`, options);
  if (!res.ok) {
    const text = await res.text();
    throw new Error(text || `HTTP ${res.status}`);
  }
  return res;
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
