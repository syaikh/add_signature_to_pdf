<script>
  import { login } from '../lib/api.js';

  let { loginEnabled = false, authRequired = false, notice = '', onSuccess } = $props();

  let username = $state('');
  let secret = $state('');
  let error = $state('');
  let loading = $state(false);

  // Mode lama: server tidak punya kredensial login, pengguna memasukkan API key.
  let useApiKey = $derived(!loginEnabled && authRequired);

  async function submit(e) {
    e.preventDefault();
    if (loading) return;
    error = '';

    if (useApiKey) {
      if (!secret.trim()) return;
    } else if (!username.trim() || !secret) {
      return;
    }

    loading = true;
    try {
      await login(useApiKey ? '' : username.trim(), secret);
      onSuccess?.();
    } catch (err) {
      error = err.message || 'Login gagal';
    } finally {
      loading = false;
      secret = '';
    }
  }
</script>

<div class="login-wrap">
  <form class="login-card" onsubmit={submit}>
    <h2>Masuk</h2>
    <p class="subtitle">
      {useApiKey
        ? 'Server belum mengatur akun login. Masukkan API key untuk melanjutkan.'
        : 'Masukkan kredensial untuk mengakses PDF Signer.'}
    </p>

    {#if notice}
      <div class="notice">{notice}</div>
    {/if}
    {#if error}
      <div class="error">{error}</div>
    {/if}

    {#if useApiKey}
      <div class="field">
        <label for="apikey">API Key</label>
        <input
          id="apikey"
          type="password"
          autocomplete="off"
          placeholder="tempel API key"
          bind:value={secret}
        />
      </div>
    {:else}
      <div class="field">
        <label for="username">Username</label>
        <input
          id="username"
          type="text"
          autocomplete="username"
          bind:value={username}
        />
      </div>
      <div class="field">
        <label for="password">Password</label>
        <input
          id="password"
          type="password"
          autocomplete="current-password"
          bind:value={secret}
        />
      </div>
    {/if}

    <button class="submit-btn" type="submit" disabled={loading}>
      {#if loading}
        Memeriksa…
      {:else if useApiKey}
        Gunakan API Key
      {:else}
        Masuk
      {/if}
    </button>
  </form>
</div>

<style>
  .login-wrap {
    display: flex;
    justify-content: center;
    margin-top: 2rem;
  }
  .login-card {
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    padding: 2rem;
    width: 100%;
    max-width: 420px;
  }
  h2 {
    margin: 0 0 0.35rem;
    color: #1a1a2e;
    text-align: center;
  }
  .subtitle {
    margin: 0 0 1.25rem;
    font-size: 0.9rem;
    color: #64748b;
    text-align: center;
  }
  .notice {
    background: #f0fdf4;
    color: #15803d;
    padding: 0.75rem 1rem;
    border-radius: 6px;
    margin-bottom: 1rem;
    border: 1px solid #bbf7d0;
    font-size: 0.9rem;
  }
  .error {
    background: #fef2f2;
    color: #dc2626;
    padding: 0.75rem 1rem;
    border-radius: 6px;
    margin-bottom: 1rem;
    border: 1px solid #fecaca;
    font-size: 0.9rem;
  }
  .field {
    margin-bottom: 1rem;
  }
  label {
    display: block;
    font-weight: 500;
    margin-bottom: 0.5rem;
    color: #334155;
    font-size: 0.9rem;
  }
  input {
    width: 100%;
    box-sizing: border-box;
    padding: 0.6rem;
    border: 1px solid #cbd5e1;
    border-radius: 6px;
    font-size: 1rem;
  }
  input:focus {
    outline: 2px solid #2563eb;
    outline-offset: -1px;
    border-color: #2563eb;
  }
  .submit-btn {
    width: 100%;
    padding: 0.75rem;
    background: #2563eb;
    color: white;
    border: none;
    border-radius: 6px;
    font-size: 1rem;
    font-weight: 600;
    cursor: pointer;
    margin-top: 0.5rem;
  }
  .submit-btn:disabled {
    background: #94a3b8;
    cursor: not-allowed;
  }
</style>
