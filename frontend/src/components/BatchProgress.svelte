<script>
  let { status, onDownload, onReset } = $props();

  let progress = $derived(
    status ? Math.round((status.completed / status.total) * 100) : 0
  );

  let done = $derived(status?.status === 'completed' || status?.status === 'failed');
</script>

<div class="batch-progress">
  <h2>Processing...</h2>

  {#if status}
    <div class="progress-bar">
      <div class="progress-fill" style="width: {progress}%"></div>
    </div>

    <div class="stats">
      <span>Total: {status.total}</span>
      <span>Completed: {status.completed}</span>
      <span>Failed: {status.failed}</span>
    </div>

    {#if status.current_file}
      <p class="current">Current: {status.current_file}</p>
    {/if}

    {#if status.failed > 0}
      <div class="errors">
        <h4>Errors:</h4>
        <ul>
          {#each Object.entries(status.errors) as [file, msg]}
            <li>{file}: {msg}</li>
          {/each}
        </ul>
      </div>
    {/if}
  {:else}
    <p>Starting...</p>
  {/if}

  {#if done}
    <div class="actions">
      <button class="btn primary" onclick={onDownload}>
        Download ZIP
      </button>
      <button class="btn" onclick={onReset}>
        Sign More
      </button>
    </div>
  {/if}
</div>

<style>
  .batch-progress {
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    padding: 2rem;
    max-width: 520px;
    margin: 0 auto;
    text-align: center;
  }
  h2 { margin-top: 0; }
  .progress-bar {
    height: 20px;
    background: #e2e8f0;
    border-radius: 10px;
    overflow: hidden;
    margin: 1rem 0;
  }
  .progress-fill {
    height: 100%;
    background: #2563eb;
    transition: width 0.3s;
  }
  .stats {
    display: flex;
    justify-content: center;
    gap: 1.5rem;
    margin: 1rem 0;
    font-size: 0.9rem;
  }
  .current {
    color: #64748b;
    font-size: 0.9rem;
  }
  .errors {
    text-align: left;
    margin: 1rem 0;
  }
  .errors ul { padding-left: 1.5rem; }
  .errors li { font-size: 0.85rem; color: #dc2626; }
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
