<script>
  import { onMount } from 'svelte';
  import UploadForm from './components/UploadForm.svelte';
  import PdfPreview from './components/PdfPreview.svelte';
  import BatchProgress from './components/BatchProgress.svelte';
  import Login from './components/Login.svelte';
  import {
    AuthError,
    detectPlaceholders,
    signSingle,
    signBulk,
    getBulkStatus,
    downloadBulk,
    getSession,
    logout,
  } from './lib/api.js';

  let authState = $state('loading'); // loading | login | ready
  let session = $state({
    authenticated: false,
    login_enabled: false,
    auth_required: false,
    username: null,
  });
  let notice = $state('');

  let step = $state('upload');
  let mode = $state('single');
  let pdfFiles = $state([]);
  let signatureFile = $state(null);
  let signerName = $state('');
  let previewData = $state(null);
  let taskId = $state(null);
  let bulkStatus = $state(null);
  let polling = $state(null);
  let error = $state('');

  onMount(async () => {
    session = await getSession();
    authState = session.authenticated ? 'ready' : 'login';
  });

  /** Kembalikan true bila sesi kedaluwarsa (pengguna dialihkan ke login). */
  function handleError(e) {
    if (e instanceof AuthError) {
      resetFlow();
      notice = e.message;
      authState = 'login';
      return true;
    }
    error = e.message || 'Terjadi kesalahan';
    return false;
  }

  async function handleLoginSuccess() {
    session = await getSession();
    if (session.authenticated) {
      notice = '';
      error = '';
      authState = 'ready';
      resetFlow();
    }
  }

  async function handleLogout() {
    await logout();
    session = { ...session, authenticated: false, username: null };
    resetFlow();
    notice = 'Anda telah keluar.';
    authState = 'login';
  }

  async function handleSingleSubmit({ pdf, signature, name }) {
    error = '';
    try {
      previewData = await detectPlaceholders(pdf, name);
      pdfFiles = [pdf];
      signatureFile = signature;
      signerName = name;
      step = 'preview';
    } catch (e) {
      handleError(e);
    }
  }

  async function handleSignDirect() {
    error = '';
    try {
      await signSingle(pdfFiles[0], signatureFile, signerName);
      step = 'upload';
    } catch (e) {
      handleError(e);
    }
  }

  async function handleBulkSubmit({ pdfs, signature, name }) {
    error = '';
    try {
      const result = await signBulk(pdfs, signature, name);
      taskId = result.task_id;
      step = 'progress';
      startPolling();
    } catch (e) {
      handleError(e);
    }
  }

  function startPolling() {
    let delay = 1000;
    const poll = async () => {
      try {
        const status = await getBulkStatus(taskId);
        bulkStatus = status;
        if (status.status === 'completed' || status.status === 'failed') {
          polling = null;
          return;
        }
        delay = Math.min(delay * 1.5, 10000);
      } catch (e) {
        polling = null;
        handleError(e);
        return;
      }
      polling = setTimeout(poll, delay);
    };
    polling = setTimeout(poll, delay);
  }

  function handleDownload() {
    downloadBulk(taskId).catch((e) => handleError(e));
  }

  function resetFlow() {
    step = 'upload';
    pdfFiles = [];
    signatureFile = null;
    signerName = '';
    previewData = null;
    taskId = null;
    bulkStatus = null;
    error = '';
    if (polling) {
      clearTimeout(polling);
      polling = null;
    }
  }

  function handleReset() {
    resetFlow();
  }
</script>

<main>
  <header class="app-header">
    <h1>PDF Signer</h1>
    {#if authState === 'ready'}
      <div class="user-bar">
        {#if session.login_enabled && session.username}
          <span class="username">{session.username}</span>
        {/if}
        {#if session.login_enabled || session.auth_required}
          <button class="logout-btn" onclick={handleLogout}>Keluar</button>
        {/if}
      </div>
    {/if}
  </header>

  {#if error && authState === 'ready'}
    <div class="error">{error}</div>
  {/if}

  {#if authState === 'loading'}
    <p class="loading">Memuat…</p>
  {:else if authState === 'login'}
    <Login
      loginEnabled={session.login_enabled}
      authRequired={session.auth_required}
      {notice}
      onSuccess={handleLoginSuccess}
    />
  {:else if step === 'upload'}
    <UploadForm
      onSingle={handleSingleSubmit}
      onBulk={handleBulkSubmit}
    />
  {:else if step === 'preview'}
    <PdfPreview
      data={previewData}
      onSign={handleSignDirect}
      onBack={handleReset}
    />
  {:else if step === 'progress'}
    <BatchProgress
      status={bulkStatus}
      onDownload={handleDownload}
      onReset={handleReset}
    />
  {/if}
</main>

<style>
  main {
    max-width: 960px;
    margin: 0 auto;
    padding: 2rem 1rem;
    font-family: system-ui, -apple-system, sans-serif;
  }
  .app-header {
    display: flex;
    align-items: center;
    justify-content: center;
    position: relative;
    margin-bottom: 2rem;
  }
  h1 {
    text-align: center;
    color: #1a1a2e;
    margin: 0;
  }
  .user-bar {
    position: absolute;
    right: 0;
    display: flex;
    align-items: center;
    gap: 0.75rem;
  }
  .username {
    font-size: 0.9rem;
    color: #64748b;
  }
  .logout-btn {
    padding: 0.35rem 0.85rem;
    background: none;
    border: 1px solid #cbd5e1;
    border-radius: 6px;
    font-size: 0.85rem;
    color: #475569;
    cursor: pointer;
  }
  .logout-btn:hover {
    background: #f1f5f9;
    border-color: #94a3b8;
  }
  .loading {
    text-align: center;
    color: #64748b;
  }
  .error {
    background: #fef2f2;
    color: #dc2626;
    padding: 0.75rem 1rem;
    border-radius: 6px;
    margin-bottom: 1rem;
    border: 1px solid #fecaca;
  }
</style>
