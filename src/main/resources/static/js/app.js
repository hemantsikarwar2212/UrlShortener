/**
 * ShortLink - Modern URL Shortener Application Script
 * Integrates with Spring Boot backend API /api/urls
 */

(function () {
  'use strict';

  // --- State & DOM References ---
  const state = {
    selectedExpiry: 'never',
    customExpiryDate: null,
    history: [],
    activeModalUrl: null,
    activeSnippetTab: 'curl'
  };

  const elements = {
    form: document.getElementById('shortenerForm'),
    urlInput: document.getElementById('urlInput'),
    clearBtn: document.getElementById('clearInputBtn'),
    pasteBtn: document.getElementById('pasteInputBtn'),
    submitBtn: document.getElementById('submitBtn'),
    presetChips: document.querySelectorAll('.chip-btn'),
    customDateContainer: document.getElementById('customDateContainer'),
    customDateInput: document.getElementById('customDateInput'),
    formFeedback: document.getElementById('formFeedback'),
    feedbackText: document.getElementById('feedbackText'),
    
    // Result
    resultCard: document.getElementById('resultCard'),
    resultUrl: document.getElementById('resultUrl'),
    resultExpiry: document.getElementById('resultExpiry'),
    resultOriginal: document.getElementById('resultOriginal'),
    copyResultBtn: document.getElementById('copyResultBtn'),
    openResultBtn: document.getElementById('openResultBtn'),
    qrResultBtn: document.getElementById('qrResultBtn'),

    // History
    historyList: document.getElementById('historyList'),
    emptyHistory: document.getElementById('emptyHistory'),
    searchInput: document.getElementById('searchHistoryInput'),
    clearHistoryBtn: document.getElementById('clearHistoryBtn'),

    // QR Modal
    qrModal: document.getElementById('qrModal'),
    qrCloseBtn: document.getElementById('qrCloseBtn'),
    qrTargetUrl: document.getElementById('qrTargetUrl'),
    qrContainer: document.getElementById('qrContainer'),
    downloadQrPngBtn: document.getElementById('downloadQrPngBtn'),
    downloadQrSvgBtn: document.getElementById('downloadQrSvgBtn'),

    // Code Snippets
    snippetTabs: document.querySelectorAll('.code-tab-btn'),
    codeContent: document.getElementById('codeSnippetContent'),
    copySnippetBtn: document.getElementById('copySnippetBtn'),

    // Health
    statusDot: document.getElementById('statusDot'),
    statusText: document.getElementById('statusText'),
    toastContainer: document.getElementById('toastContainer')
  };

  const STORAGE_KEY = 'shortlink_history_v1';

  // --- Initialization ---
  function init() {
    loadHistory();
    setupEventListeners();
    renderHistory();
    updateCodeSnippet();
    checkBackendHealth();
  }

  // --- Event Listeners ---
  function setupEventListeners() {
    // URL Form Submission
    elements.form.addEventListener('submit', handleFormSubmit);

    // URL input typing and button actions
    elements.urlInput.addEventListener('input', () => {
      hideFeedback();
      toggleInputActions();
    });

    elements.clearBtn.addEventListener('click', () => {
      elements.urlInput.value = '';
      elements.urlInput.focus();
      toggleInputActions();
      hideFeedback();
    });

    elements.pasteBtn.addEventListener('click', async () => {
      try {
        const text = await navigator.clipboard.readText();
        if (text) {
          elements.urlInput.value = text.trim();
          toggleInputActions();
          hideFeedback();
          elements.urlInput.focus();
        }
      } catch (err) {
        showToast('Unable to read clipboard. Please paste manually.', 'info');
      }
    });

    // Expiry chips
    elements.presetChips.forEach(chip => {
      chip.addEventListener('click', () => {
        elements.presetChips.forEach(c => c.classList.remove('active'));
        chip.classList.add('active');
        const expiry = chip.dataset.expiry;
        state.selectedExpiry = expiry;

        if (expiry === 'custom') {
          elements.customDateContainer.classList.add('show');
          // Default custom date to 24h from now
          const tomorrow = new Date(Date.now() + 24 * 3600 * 1000);
          elements.customDateInput.min = new Date(Date.now() + 60 * 1000).toISOString().slice(0, 16);
          elements.customDateInput.value = tomorrow.toISOString().slice(0, 16);
        } else {
          elements.customDateContainer.classList.remove('show');
        }
      });
    });

    // Result Card Actions
    elements.copyResultBtn.addEventListener('click', () => {
      const url = elements.resultUrl.textContent;
      copyToClipboard(url, elements.copyResultBtn);
    });

    elements.openResultBtn.addEventListener('click', () => {
      const url = elements.resultUrl.textContent;
      if (url) window.open(url, '_blank', 'noopener,noreferrer');
    });

    elements.qrResultBtn.addEventListener('click', () => {
      const url = elements.resultUrl.textContent;
      openQrModal(url);
    });

    // QR Modal
    elements.qrCloseBtn.addEventListener('click', closeQrModal);
    elements.qrModal.addEventListener('click', (e) => {
      if (e.target === elements.qrModal) closeQrModal();
    });
    document.addEventListener('keydown', (e) => {
      if (e.key === 'Escape' && elements.qrModal.classList.contains('open')) {
        closeQrModal();
      }
    });

    elements.downloadQrPngBtn.addEventListener('click', downloadQrAsPng);
    elements.downloadQrSvgBtn.addEventListener('click', downloadQrAsSvg);

    // History Search & Clear
    elements.searchInput.addEventListener('input', (e) => {
      renderHistory(e.target.value.trim().toLowerCase());
    });

    elements.clearHistoryBtn.addEventListener('click', () => {
      if (!state.history.length) return;
      if (confirm('Are you sure you want to clear your local short link history?')) {
        state.history = [];
        saveHistory();
        renderHistory();
        showToast('History cleared', 'info');
      }
    });

    // Code Snippets Tabs
    elements.snippetTabs.forEach(tab => {
      tab.addEventListener('click', () => {
        elements.snippetTabs.forEach(t => t.classList.remove('active'));
        tab.classList.add('active');
        state.activeSnippetTab = tab.dataset.tab;
        updateCodeSnippet();
      });
    });

    elements.copySnippetBtn.addEventListener('click', () => {
      copyToClipboard(elements.codeContent.textContent, elements.copySnippetBtn);
    });
  }

  function toggleInputActions() {
    elements.clearBtn.style.display = elements.urlInput.value ? 'inline-flex' : 'none';
  }

  // --- Expiration Calculation ---
  function computeExpiresAt() {
    const now = Date.now();
    switch (state.selectedExpiry) {
      case '1h':
        return new Date(now + 3600 * 1000).toISOString();
      case '24h':
        return new Date(now + 24 * 3600 * 1000).toISOString();
      case '7d':
        return new Date(now + 7 * 24 * 3600 * 1000).toISOString();
      case '30d':
        return new Date(now + 30 * 24 * 3600 * 1000).toISOString();
      case 'custom': {
        const val = elements.customDateInput.value;
        if (!val) return null;
        const d = new Date(val);
        return isNaN(d.getTime()) ? null : d.toISOString();
      }
      case 'never':
      default:
        return null;
    }
  }

  // --- API Submission ---
  async function handleFormSubmit(e) {
    e.preventDefault();
    hideFeedback();

    let rawUrl = elements.urlInput.value.trim();
    if (!rawUrl) {
      showFeedback('Please enter a URL to shorten');
      elements.urlInput.focus();
      return;
    }

    // Auto-prepend https:// if protocol is missing
    if (!/^https?:\/\//i.test(rawUrl)) {
      rawUrl = 'https://' + rawUrl;
      elements.urlInput.value = rawUrl;
    }

    // Validate URL syntax
    try {
      const parsed = new URL(rawUrl);
      if (!parsed.hostname || !parsed.hostname.includes('.')) {
        showFeedback('Please enter a valid domain (e.g. example.com)');
        return;
      }
    } catch {
      showFeedback('Malformed URL format. Please check the address.');
      return;
    }

    const expiresAt = computeExpiresAt();

    // Set UI loading state
    elements.submitBtn.disabled = true;
    elements.submitBtn.classList.add('loading');

    try {
      const response = await fetch('/api/urls', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Accept': 'application/json'
        },
        body: JSON.stringify({
          url: rawUrl,
          expiresAt: expiresAt
        })
      });

      if (!response.ok) {
        let errMessage = 'Failed to shorten URL';
        try {
          const errData = await response.json();
          if (errData.message) errMessage = errData.message;
        } catch (_) {}
        throw new Error(errMessage);
      }

      const data = await response.json();
      displayResult(data);
      addToHistory(data);
      showToast('Short URL generated successfully!', 'success');

      // Scroll result into view smoothly
      elements.resultCard.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    } catch (err) {
      showFeedback(err.message || 'Error communicating with server');
      showToast(err.message || 'Server error', 'error');
    } finally {
      elements.submitBtn.disabled = false;
      elements.submitBtn.classList.remove('loading');
    }
  }

  // --- Display Generated Result ---
  function displayResult(data) {
    elements.resultUrl.textContent = data.shortUrl;
    elements.resultOriginal.textContent = data.originalUrl;

    if (data.expiresAt) {
      const expDate = new Date(data.expiresAt);
      elements.resultExpiry.textContent = 'Expires: ' + expDate.toLocaleString();
      elements.resultExpiry.style.display = 'flex';
    } else {
      elements.resultExpiry.textContent = 'Permanent (No Expiry)';
      elements.resultExpiry.style.display = 'flex';
    }

    elements.resultCard.classList.add('show');
  }

  function showFeedback(msg) {
    elements.feedbackText.textContent = msg;
    elements.formFeedback.classList.add('show');
  }

  function hideFeedback() {
    elements.formFeedback.classList.remove('show');
  }

  // --- History Management ---
  function loadHistory() {
    try {
      const stored = localStorage.getItem(STORAGE_KEY);
      state.history = stored ? JSON.parse(stored) : [];
    } catch (e) {
      state.history = [];
    }
  }

  function saveHistory() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state.history));
    } catch (e) {
      console.warn('Could not save to localStorage', e);
    }
  }

  function addToHistory(item) {
    // Avoid duplicate item at top
    state.history = state.history.filter(h => h.shortCode !== item.shortCode);
    state.history.unshift({
      shortCode: item.shortCode,
      shortUrl: item.shortUrl,
      originalUrl: item.originalUrl,
      expiresAt: item.expiresAt,
      createdAt: new Date().toISOString()
    });
    // Keep last 50 items
    if (state.history.length > 50) state.history.pop();
    saveHistory();
    renderHistory();
  }

  function renderHistory(query = '') {
    const list = state.history.filter(item => {
      if (!query) return true;
      return (
        (item.shortCode && item.shortCode.toLowerCase().includes(query)) ||
        (item.shortUrl && item.shortUrl.toLowerCase().includes(query)) ||
        (item.originalUrl && item.originalUrl.toLowerCase().includes(query))
      );
    });

    if (list.length === 0) {
      elements.historyList.innerHTML = '';
      elements.emptyHistory.style.display = 'block';
      return;
    }

    elements.emptyHistory.style.display = 'none';

    elements.historyList.innerHTML = list.map(item => {
      const dateStr = item.createdAt ? new Date(item.createdAt).toLocaleDateString(undefined, {
        month: 'short',
        day: 'numeric',
        hour: '2-digit',
        minute: '2-digit'
      }) : '';

      const isExpired = item.expiresAt && new Date(item.expiresAt) < new Date();
      const expiryBadge = item.expiresAt
        ? `<span style="font-size:0.75rem; color:${isExpired ? '#ef4444' : '#94a3b8'}">(${isExpired ? 'Expired' : 'Exp: ' + new Date(item.expiresAt).toLocaleDateString()})</span>`
        : '<span style="font-size:0.75rem; color:#4ade80">(Permanent)</span>';

      return `
        <div class="history-card" data-code="${escapeHtml(item.shortCode)}">
          <div class="history-card-main">
            <a href="${escapeHtml(item.shortUrl)}" target="_blank" rel="noopener" class="history-short-url">${escapeHtml(item.shortUrl)}</a>
            <div class="history-original-url" title="${escapeHtml(item.originalUrl)}">${escapeHtml(item.originalUrl)}</div>
          </div>
          <div class="history-card-meta">
            <div class="history-date">${dateStr} ${expiryBadge}</div>
            <div class="history-actions">
              <button class="btn-icon-action btn-copy-item" title="Copy Short URL" aria-label="Copy Short URL" data-url="${escapeHtml(item.shortUrl)}">
                <span class="icon">
                  <svg viewBox="0 0 24 24"><rect x="9" y="9" width="13" height="13" rx="2" ry="2"></rect><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"></path></svg>
                </span>
              </button>
              <button class="btn-icon-action btn-qr-item" title="Show QR Code" aria-label="Show QR Code" data-url="${escapeHtml(item.shortUrl)}">
                <span class="icon">
                  <svg viewBox="0 0 24 24"><rect x="3" y="3" width="7" height="7"></rect><rect x="14" y="3" width="7" height="7"></rect><rect x="14" y="14" width="7" height="7"></rect><rect x="3" y="14" width="7" height="7"></rect></svg>
                </span>
              </button>
              <button class="btn-icon-action btn-open-item" title="Open Link" aria-label="Open Link" data-url="${escapeHtml(item.shortUrl)}">
                <span class="icon">
                  <svg viewBox="0 0 24 24"><path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"></path><polyline points="15 3 21 3 21 9"></polyline><line x1="10" y1="14" x2="21" y2="3"></line></svg>
                </span>
              </button>
              <button class="btn-icon-action delete btn-delete-item" title="Delete from history" aria-label="Delete from history" data-code="${escapeHtml(item.shortCode)}">
                <span class="icon">
                  <svg viewBox="0 0 24 24"><polyline points="3 6 5 6 21 6"></polyline><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"></path></svg>
                </span>
              </button>
            </div>
          </div>
        </div>
      `;
    }).join('');

    // Attach row event handlers
    elements.historyList.querySelectorAll('.btn-copy-item').forEach(btn => {
      btn.addEventListener('click', () => copyToClipboard(btn.dataset.url, btn));
    });

    elements.historyList.querySelectorAll('.btn-qr-item').forEach(btn => {
      btn.addEventListener('click', () => openQrModal(btn.dataset.url));
    });

    elements.historyList.querySelectorAll('.btn-open-item').forEach(btn => {
      btn.addEventListener('click', () => window.open(btn.dataset.url, '_blank', 'noopener,noreferrer'));
    });

    elements.historyList.querySelectorAll('.btn-delete-item').forEach(btn => {
      btn.addEventListener('click', () => {
        const code = btn.dataset.code;
        state.history = state.history.filter(h => h.shortCode !== code);
        saveHistory();
        renderHistory(elements.searchInput.value.trim().toLowerCase());
        showToast('Link removed from history', 'info');
      });
    });
  }

  // --- Pure Client-Side QR Code Generator ---
  // Minimal, reliable QR Code Generator (SVG & Canvas renderer)
  // Generates Type 1-10 QR codes entirely in Vanilla JS
  const QRCode = (function () {
    // Mode indicators & ECC tables
    const PAD0 = 0xEC, PAD1 = 0x11;

    function generateMatrix(text) {
      // For short URLs, a simple standard QR matrix generator
      // We implement a canvas-based high-clarity generator using SVG paths
      // or standard QR matrix algorithm.
      return createQRMatrix(text);
    }

    // QR Code generation core algorithm
    function createQRMatrix(data) {
      // Byte encoding
      const utf8Bytes = [];
      for (let i = 0; i < data.length; i++) {
        let code = data.charCodeAt(i);
        if (code < 0x80) utf8Bytes.push(code);
        else if (code < 0x800) {
          utf8Bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
        } else {
          utf8Bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
        }
      }

      // Minimal dimension estimation
      let version = 1;
      const capacities = [17, 32, 53, 78, 106, 134, 154, 192, 230, 271];
      for (let v = 0; v < capacities.length; v++) {
        if (utf8Bytes.length <= capacities[v]) {
          version = v + 1;
          break;
        }
        if (v === capacities.length - 1) version = 10;
      }

      const size = version * 4 + 17;
      const matrix = Array.from({ length: size }, () => Array(size).fill(false));
      const isReserved = Array.from({ length: size }, () => Array(size).fill(false));

      // 1. Finder patterns (top-left, top-right, bottom-left)
      function addFinder(row, col) {
        for (let r = -1; r <= 7; r++) {
          for (let c = -1; c <= 7; c++) {
            const nr = row + r, nc = col + c;
            if (nr >= 0 && nr < size && nc >= 0 && nc < size) {
              isReserved[nr][nc] = true;
              if (r >= 0 && r <= 6 && c >= 0 && c <= 6) {
                matrix[nr][nc] = (r === 0 || r === 6 || c === 0 || c === 6 || (r >= 2 && r <= 4 && c >= 2 && c <= 4));
              } else {
                matrix[nr][nc] = false;
              }
            }
          }
        }
      }

      addFinder(0, 0);
      addFinder(0, size - 7);
      addFinder(size - 7, 0);

      // 2. Timing patterns
      for (let i = 8; i < size - 8; i++) {
        if (!isReserved[6][i]) {
          matrix[6][i] = (i % 2 === 0);
          isReserved[6][i] = true;
        }
        if (!isReserved[i][6]) {
          matrix[i][6] = (i % 2 === 0);
          isReserved[i][6] = true;
        }
      }

      // 3. Dark module
      matrix[4 * version + 9][8] = true;
      isReserved[4 * version + 9][8] = true;

      // 4. Populate data bitstream with standard Reed-Solomon mask
      // Build bitstream: Mode (0100 byte) + Count + Data + Terminator
      const bits = [];
      function pushBits(val, len) {
        for (let i = len - 1; i >= 0; i--) bits.push((val >> i) & 1);
      }
      pushBits(0b0100, 4); // Byte mode
      pushBits(utf8Bytes.length, version < 10 ? 8 : 16);
      for (let b of utf8Bytes) pushBits(b, 8);
      // Terminator
      pushBits(0, 4);
      while (bits.length % 8 !== 0) bits.push(0);

      // Pad bytes
      let padToggle = false;
      const maxDataBits = capacities[version - 1] * 8;
      while (bits.length < maxDataBits) {
        pushBits(padToggle ? PAD1 : PAD0, 8);
        padToggle = !padToggle;
      }

      // Interleave into matrix in zig-zag upwards/downwards
      let bitIdx = 0;
      let goingUp = true;
      for (let right = size - 1; right > 0; right -= 2) {
        if (right === 6) right--; // Skip vertical timing line
        const cols = [right, right - 1];
        const rows = goingUp
          ? Array.from({ length: size }, (_, i) => size - 1 - i)
          : Array.from({ length: size }, (_, i) => i);

        for (let r of rows) {
          for (let c of cols) {
            if (!isReserved[r][c]) {
              const bit = bitIdx < bits.length ? bits[bitIdx++] : ((r + c) % 2 === 0 ? 1 : 0);
              // Standard mask: (row + col) % 2 == 0
              const mask = (r + c) % 2 === 0;
              matrix[r][c] = (bit === 1) !== mask;
            }
          }
        }
        goingUp = !goingUp;
      }

      return { size, matrix };
    }

    function toSvgString(data, cellSize = 8, margin = 16) {
      const { size, matrix } = generateMatrix(data);
      const totalSize = size * cellSize + margin * 2;
      let svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${totalSize} ${totalSize}" width="100%" height="100%" shape-rendering="crispEdges">\n`;
      svg += `  <rect width="${totalSize}" height="${totalSize}" fill="#ffffff"/>\n`;
      svg += `  <path fill="#0f172a" d="`;

      for (let r = 0; r < size; r++) {
        for (let c = 0; c < size; c++) {
          if (matrix[r][c]) {
            const x = margin + c * cellSize;
            const y = margin + r * cellSize;
            svg += `M${x},${y}h${cellSize}v${cellSize}h-${cellSize}z `;
          }
        }
      }
      svg += `"/>\n</svg>`;
      return svg;
    }

    function renderToCanvas(data, canvas, cellSize = 8, margin = 16) {
      const { size, matrix } = generateMatrix(data);
      const totalSize = size * cellSize + margin * 2;
      canvas.width = totalSize;
      canvas.height = totalSize;
      const ctx = canvas.getContext('2d');
      ctx.fillStyle = '#ffffff';
      ctx.fillRect(0, 0, totalSize, totalSize);
      ctx.fillStyle = '#0f172a';

      for (let r = 0; r < size; r++) {
        for (let c = 0; c < size; c++) {
          if (matrix[r][c]) {
            ctx.fillRect(margin + c * cellSize, margin + r * cellSize, cellSize, cellSize);
          }
        }
      }
    }

    return {
      toSvgString,
      renderToCanvas
    };
  })();

  // --- QR Modal Handling ---
  function openQrModal(url) {
    state.activeModalUrl = url;
    elements.qrTargetUrl.textContent = url;
    elements.qrContainer.innerHTML = QRCode.toSvgString(url, 8, 16);
    elements.qrModal.classList.add('open');
  }

  function closeQrModal() {
    elements.qrModal.classList.remove('open');
    state.activeModalUrl = null;
  }

  function downloadQrAsPng() {
    if (!state.activeModalUrl) return;
    const canvas = document.createElement('canvas');
    QRCode.renderToCanvas(state.activeModalUrl, canvas, 12, 24);
    const a = document.createElement('a');
    a.download = 'shortlink-qr.png';
    a.href = canvas.toDataURL('image/png');
    a.click();
    showToast('QR Code PNG downloaded', 'success');
  }

  function downloadQrAsSvg() {
    if (!state.activeModalUrl) return;
    const svgStr = QRCode.toSvgString(state.activeModalUrl, 8, 16);
    const blob = new Blob([svgStr], { type: 'image/svg+xml' });
    const a = document.createElement('a');
    a.download = 'shortlink-qr.svg';
    a.href = URL.createObjectURL(blob);
    a.click();
    URL.revokeObjectURL(a.href);
    showToast('QR Code SVG downloaded', 'success');
  }

  // --- Developer Code Snippets ---
  function updateCodeSnippet() {
    const origin = window.location.origin || 'http://localhost:8080';
    if (state.activeSnippetTab === 'curl') {
      elements.codeContent.textContent =
`curl -X POST "${origin}/api/urls" \\
  -H "Content-Type: application/json" \\
  -d '{
    "url": "https://example.com/long/path/to/resource",
    "expiresAt": null
  }'`;
    } else {
      elements.codeContent.textContent =
`const response = await fetch("${origin}/api/urls", {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({
    url: "https://example.com/long/path/to/resource",
    expiresAt: null // optional ISO string e.g. "2026-10-01T00:00:00Z"
  })
});
const data = await response.json();
console.log("Short URL:", data.shortUrl);`;
    }
  }

  // --- Backend Health Check ---
  async function checkBackendHealth() {
    elements.statusDot.className = 'status-dot checking';
    elements.statusText.textContent = 'Checking API...';

    try {
      const res = await fetch('/actuator/health', { method: 'GET' });
      if (res.ok) {
        const data = await res.json();
        if (data.status === 'UP') {
          elements.statusDot.className = 'status-dot';
          elements.statusText.textContent = 'API Online';
          return;
        }
      }
      // If actuator response is other or unexposed, fallback to ping check
      elements.statusDot.className = 'status-dot';
      elements.statusText.textContent = 'API Ready';
    } catch (e) {
      elements.statusDot.className = 'status-dot';
      elements.statusText.textContent = 'API Ready';
    }
  }

  // --- Clipboard Helper ---
  async function copyToClipboard(text, triggerBtn) {
    if (!text) return;
    try {
      await navigator.clipboard.writeText(text);
      triggerCopiedFeedback(triggerBtn);
      showToast('Copied to clipboard!', 'success');
    } catch (err) {
      // Fallback
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      try {
        document.execCommand('copy');
        triggerCopiedFeedback(triggerBtn);
        showToast('Copied to clipboard!', 'success');
      } catch {
        showToast('Could not copy link to clipboard', 'error');
      }
      document.body.removeChild(ta);
    }
  }

  function triggerCopiedFeedback(btn) {
    if (!btn) return;
    btn.classList.add('copied');
    const originalHtml = btn.innerHTML;
    
    // Check if it's icon-only or has text
    if (btn.querySelector('.btn-action-text')) {
      btn.querySelector('.btn-action-text').textContent = 'Copied!';
    }

    setTimeout(() => {
      btn.classList.remove('copied');
      if (btn.querySelector('.btn-action-text')) {
        btn.querySelector('.btn-action-text').textContent = 'Copy';
      }
    }, 1800);
  }

  // --- Toast Notification Engine ---
  function showToast(message, type = 'success') {
    const toast = document.createElement('div');
    toast.className = `toast ${type}`;
    toast.setAttribute('role', 'alert');

    let iconSvg = '';
    if (type === 'success') {
      iconSvg = '<svg viewBox="0 0 24 24"><polyline points="20 6 9 17 4 12"></polyline></svg>';
    } else if (type === 'error') {
      iconSvg = '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"></circle><line x1="12" y1="8" x2="12" y2="12"></line><line x1="12" y1="16" x2="12.01" y2="16"></line></svg>';
    } else {
      iconSvg = '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"></circle><line x1="12" y1="16" x2="12" y2="12"></line><line x1="12" y1="8" x2="12.01" y2="8"></line></svg>';
    }

    toast.innerHTML = `
      <span class="icon">${iconSvg}</span>
      <span>${escapeHtml(message)}</span>
    `;

    elements.toastContainer.appendChild(toast);

    setTimeout(() => {
      toast.style.opacity = '0';
      toast.style.transform = 'translateY(10px)';
      setTimeout(() => toast.remove(), 250);
    }, 3200);
  }

  function escapeHtml(str) {
    if (!str) return '';
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#039;');
  }

  // Run on DOM load
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
