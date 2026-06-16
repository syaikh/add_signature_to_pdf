<script>
  import UploadForm from './components/UploadForm.svelte';
  import PdfPreview from './components/PdfPreview.svelte';
  import BatchProgress from './components/BatchProgress.svelte';
  import { detectPlaceholders, signSingle, signBulk, getBulkStatus, downloadBulk } from './lib/api.js';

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

  async function handleSingleSubmit({ pdf, signature, name }) {
    error = '';
    try {
      previewData = await detectPlaceholders(pdf, name);
      pdfFiles = [pdf];
      signatureFile = signature;
      signerName = name;
      step = 'preview';
    } catch (e) {
      error = e.message;
    }
  }

  async function handleSignDirect() {
    error = '';
    try {
      await signSingle(pdfFiles[0], signatureFile, signerName);
      step = 'upload';
    } catch (e) {
      error = e.message;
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
      error = e.message;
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
      } catch {
        polling = null;
        return;
      }
      polling = setTimeout(poll, delay);
    };
    polling = setTimeout(poll, delay);
  }

  function handleDownload() {
    downloadBulk(taskId);
  }

  function handleReset() {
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
</script>

<main>
  <h1>PDF Signer</h1>

  {#if error}
    <div class="error">{error}</div>
  {/if}

  {#if step === 'upload'}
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
  h1 {
    text-align: center;
    color: #1a1a2e;
    margin-bottom: 2rem;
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
