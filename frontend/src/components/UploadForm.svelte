<script>
  let { onSingle, onBulk } = $props();

  let mode = $state('single');
  let pdfFiles = $state([]);
  let signatureFile = $state(null);
  let signerName = $state('');

  function handlePdfChange(e) {
    pdfFiles = Array.from(e.target.files || []);
  }

  function handleSignatureChange(e) {
    signatureFile = (e.target.files || [])[0] || null;
  }

  function submit() {
    if (!pdfFiles.length || !signatureFile || !signerName.trim()) return;
    if (mode === 'single') {
      onSingle({ pdf: pdfFiles[0], signature: signatureFile, name: signerName.trim() });
    } else {
      onBulk({ pdfs: pdfFiles, signature: signatureFile, name: signerName.trim() });
    }
  }

  function formatSize(bytes) {
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
  }
</script>

<div class="upload-form">
  <div class="mode-selector">
    <span class="mode-label">Mode:</span>
    <div class="mode-tabs">
      <button
        class="mode-tab"
        class:active={mode === 'single'}
        onclick={() => mode = 'single'}
      >Single File</button>
      <button
        class="mode-tab"
        class:active={mode === 'bulk'}
        onclick={() => mode = 'bulk'}
      >Bulk Sign</button>
    </div>
  </div>

  <div class="field">
    <label for="pdfs">
      {mode === 'single' ? 'PDF File' : 'PDF Files (select multiple)'}
    </label>
    <input
      id="pdfs"
      type="file"
      accept=".pdf"
      multiple={mode === 'bulk'}
      onchange={handlePdfChange}
    />
    {#if pdfFiles.length > 0}
      <div class="file-list">
        {#each pdfFiles as f}
          <span class="file-tag">{f.name} ({formatSize(f.size)})</span>
        {/each}
      </div>
    {/if}
  </div>

  <div class="field">
    <label for="signature">Signature Image (PNG/JPG)</label>
    <input
      id="signature"
      type="file"
      accept="image/png,image/jpeg,image/jpg"
      onchange={handleSignatureChange}
    />
    {#if signatureFile}
      <div class="file-tag">{signatureFile.name}</div>
    {/if}
  </div>

  <div class="field">
    <label for="name">Signer Name</label>
    <input
      id="name"
      type="text"
      placeholder="e.g. Budi Santoso"
      bind:value={signerName}
    />
  </div>

  <button
    class="submit-btn"
    disabled={!pdfFiles.length || !signatureFile || !signerName.trim()}
    onclick={submit}
  >
    {mode === 'single' ? 'Preview & Sign' : 'Sign All PDFs'}
  </button>
</div>

<style>
  .upload-form {
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    padding: 2rem;
    max-width: 520px;
    margin: 0 auto;
  }
  .mode-selector {
    display: flex;
    align-items: center;
    gap: 0.75rem;
    margin-bottom: 1.5rem;
    padding-bottom: 0.75rem;
    border-bottom: 1px solid #e2e8f0;
  }
  .mode-label {
    font-size: 0.85rem;
    font-weight: 600;
    color: #64748b;
    text-transform: uppercase;
    letter-spacing: 0.05em;
  }
  .mode-tabs {
    display: flex;
    gap: 0;
  }
  .mode-tab {
    padding: 0.35rem 1rem;
    border: none;
    border-bottom: 2px solid transparent;
    background: none;
    font-size: 0.9rem;
    font-weight: 500;
    color: #94a3b8;
    transition: color 0.15s, border-color 0.15s;
  }
  .mode-tab:hover {
    color: #64748b;
    cursor: pointer;
  }
  .mode-tab.active {
    color: #2563eb;
    border-bottom-color: #2563eb;
  }
  .field {
    margin-bottom: 1.25rem;
  }
  label {
    display: block;
    font-weight: 500;
    margin-bottom: 0.5rem;
    color: #334155;
  }
  input[type="file"],
  input[type="text"] {
    width: 100%;
    padding: 0.5rem;
    border: 1px solid #cbd5e1;
    border-radius: 6px;
    box-sizing: border-box;
  }
  input[type="text"] {
    font-size: 1rem;
  }
  .file-list {
    display: flex;
    flex-wrap: wrap;
    gap: 0.25rem;
    margin-top: 0.5rem;
  }
  .file-tag {
    display: inline-block;
    background: #e2e8f0;
    padding: 0.2rem 0.5rem;
    border-radius: 4px;
    font-size: 0.85rem;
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
  }
  .submit-btn:disabled {
    background: #94a3b8;
    cursor: not-allowed;
  }
</style>
