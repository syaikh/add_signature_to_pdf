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
  <div class="mode-toggle">
    <button
      class="toggle-btn"
      class:active={mode === 'single'}
      onclick={() => mode = 'single'}
    >Single File</button>
    <button
      class="toggle-btn"
      class:active={mode === 'bulk'}
      onclick={() => mode = 'bulk'}
    >Bulk Sign</button>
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
  .mode-toggle {
    display: flex;
    gap: 0.5rem;
    margin-bottom: 1.5rem;
  }
  .toggle-btn {
    flex: 1;
    padding: 0.5rem 1rem;
    border: 2px solid #e2e8f0;
    background: white;
    border-radius: 6px;
    cursor: pointer;
    font-weight: 500;
  }
  .toggle-btn.active {
    border-color: #3b82f6;
    background: #eff6ff;
    color: #2563eb;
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
