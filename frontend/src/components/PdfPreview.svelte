<script>
  let { data, onSign, onBack } = $props();

  let currentPage = $state(0);
  let pages = $derived(data?.pages || []);
  let page = $derived(pages[currentPage] || null);
</script>

<div class="preview">
  <div class="header">
    <h2>Preview & Sign</h2>
    <span class="page-info">{currentPage + 1} / {pages.length} pages</span>
  </div>

  {#if page}
    <div class="page-info-box">
      <p>{page.placeholders.length} placeholder(s) detected</p>
    </div>

    <div class="nav">
      <button disabled={currentPage === 0} onclick={() => currentPage--}>Previous</button>
      <button disabled={currentPage >= pages.length - 1} onclick={() => currentPage++}>Next</button>
    </div>
  {/if}

  <div class="actions">
    <button class="btn" onclick={onBack}>Back</button>
    <button class="btn primary" onclick={onSign}>Confirm & Download</button>
  </div>
</div>

<style>
  .preview {
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    padding: 2rem;
    max-width: 640px;
    margin: 0 auto;
  }
  .header {
    display: flex;
    justify-content: space-between;
    align-items: center;
  }
  .header h2 { margin: 0; }
  .page-info { color: #64748b; font-size: 0.9rem; }
  .page-info-box {
    background: #eff6ff;
    border: 1px solid #bfdbfe;
    border-radius: 6px;
    padding: 1rem;
    margin: 1rem 0;
    text-align: center;
  }
  .nav {
    display: flex;
    gap: 0.5rem;
    justify-content: center;
    margin: 1rem 0;
  }
  .nav button {
    padding: 0.4rem 1rem;
    border: 1px solid #cbd5e1;
    background: white;
    border-radius: 4px;
    cursor: pointer;
  }
  .nav button:disabled { opacity: 0.5; cursor: not-allowed; }
  .actions {
    display: flex;
    gap: 0.75rem;
    justify-content: center;
    margin-top: 1.5rem;
  }
  .btn {
    padding: 0.6rem 1.5rem;
    border-radius: 6px;
    border: 1px solid #cbd5e1;
    background: white;
    cursor: pointer;
    font-weight: 500;
  }
  .btn.primary {
    background: #2563eb;
    color: white;
    border-color: #2563eb;
  }
</style>
