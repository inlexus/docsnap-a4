(function () {
  'use strict';

  const FILTER_LABELS = {
    original: 'Ảnh gốc',
    enhanced: 'Làm sạch',
    bw: 'Đen trắng'
  };

  // ---------------- IndexedDB Storage (ArrayBuffer-backed for 100% iOS Safari reliability) ----------------
  const DB_NAME = 'DocSnapA4_DB';
  const DB_VERSION = 1;
  const STORE_PDFS = 'pdfs';

  function openDb() {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(STORE_PDFS)) {
          db.createObjectStore(STORE_PDFS, { keyPath: 'id' });
        }
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }

  async function dbSavePdf(record) {
    const db = await openDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_PDFS, 'readwrite');
      tx.objectStore(STORE_PDFS).put(record);
      tx.oncomplete = () => { db.close(); resolve(); };
      tx.onerror = () => { db.close(); reject(tx.error); };
    });
  }

  async function dbListPdfs() {
    const db = await openDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_PDFS, 'readonly');
      const req = tx.objectStore(STORE_PDFS).getAll();
      req.onsuccess = () => {
        db.close();
        const items = (req.result || []).sort((a, b) => b.createdAt - a.createdAt);
        resolve(items);
      };
      req.onerror = () => { db.close(); reject(req.error); };
    });
  }

  async function dbDeletePdf(id) {
    const db = await openDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_PDFS, 'readwrite');
      tx.objectStore(STORE_PDFS).delete(id);
      tx.oncomplete = () => { db.close(); resolve(); };
      tx.onerror = () => { db.close(); reject(tx.error); };
    });
  }

  async function dbDeletePdfs(ids) {
    if (!ids || !ids.length) return;
    const db = await openDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_PDFS, 'readwrite');
      const store = tx.objectStore(STORE_PDFS);
      ids.forEach((id) => store.delete(id));
      tx.oncomplete = () => { db.close(); resolve(); };
      tx.onerror = () => { db.close(); reject(tx.error); };
    });
  }

  // ---------------- App State ----------------
  const state = {
    currentTab: 'scanner',
    pages: [], // { id, blob, rotationDegrees, cropRect, filter, thumbUrl }
    marginPt: 20,
    quality: 'standard',
    autoLandscape: false,
    isGenerating: false,
    savedPdfs: [],
    isSelectionMode: false,
    selectedPdfIds: new Set(),
    activePreviewRecord: null,
    activePreviewUrls: [],
    savedThumbUrls: new Map(),
    editor: {
      pageId: null,
      sourceImg: null,
      baseRotatedCanvas: null,
      rotationDegrees: 0,
      cropRect: { left: 0, top: 0, right: 1, bottom: 1 },
      filter: 'original',
      dragTarget: null,
      dragStartPt: null,
      dragStartRect: null
    },
    liveStream: null,
    liveSnapCount: 0,
    deferredInstallPrompt: null
  };

  // ---------------- DOM Helpers ----------------
  const $ = (id) => document.getElementById(id);

  function defaultPdfBaseName() {
    const d = new Date();
    const pad = (n) => String(n).padStart(2, '0');
    return `TaiLieu_${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}_${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
  }

  function sanitizeFileName(raw) {
    const trimmed = (raw || '').trim() || defaultPdfBaseName();
    return trimmed.replace(/[\\/:*?"<>|]/g, '_');
  }

  function formatBytes(bytes) {
    if (bytes < 1024) return `${bytes} B`;
    const kb = bytes / 1024;
    if (kb < 1024) return `${kb.toFixed(1)} KB`;
    return `${(kb / 1024).toFixed(2)} MB`;
  }

  function formatDate(ts) {
    const d = new Date(ts);
    const pad = (n) => String(n).padStart(2, '0');
    return `${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
  }

  let toastTimer = null;
  function showToast(msg, durationMs = 2600) {
    const bar = $('toastBar');
    bar.textContent = msg;
    bar.hidden = false;
    clearTimeout(toastTimer);
    if (durationMs > 0) {
      toastTimer = setTimeout(() => { bar.hidden = true; }, durationMs);
    }
  }

  function showModal({ title, bodyHtml, actions }) {
    $('modalTitle').textContent = title;
    $('modalBody').innerHTML = bodyHtml;
    const actWrap = $('modalActions');
    actWrap.innerHTML = '';
    actions.forEach((act) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `btn ${act.className || 'btn-outline'}`;
      btn.textContent = act.label;
      btn.onclick = () => {
        if (act.onClick) {
          const shouldClose = act.onClick();
          if (shouldClose === false) return;
        }
        $('modalBackdrop').hidden = true;
      };
      actWrap.appendChild(btn);
    });
    $('modalBackdrop').hidden = false;
  }

  // ---------------- Page Thumbnail Rendering ----------------
  async function buildPageThumbUrl(page) {
    const img = await DocSnapEngine.loadImageFromBlobOrUrl(page.blob);
    const canvas = DocSnapEngine.renderProcessedCanvas(img, {
      rotationDegrees: page.rotationDegrees,
      cropRect: page.cropRect,
      filter: page.filter,
      maxSide: 620
    });
    return new Promise((resolve) => {
      canvas.toBlob(
        (blob) => {
          canvas.width = 1;
          canvas.height = 1;
          resolve(blob ? URL.createObjectURL(blob) : '');
        },
        'image/jpeg',
        0.84
      );
    });
  }

  async function addImageBlobs(blobs) {
    if (!blobs || !blobs.length) return;
    showToast(`Đang thêm ${blobs.length} trang...`, 0);

    for (const blob of blobs) {
      try {
        const page = {
          id: `${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
          blob,
          rotationDegrees: 0,
          cropRect: { left: 0, top: 0, right: 1, bottom: 1 },
          filter: 'enhanced',
          thumbUrl: ''
        };
        page.thumbUrl = await buildPageThumbUrl(page);
        state.pages.push(page);
      } catch (err) {
        console.error(err);
      }
    }

    state.currentTab = 'scanner';
    renderApp();
    showToast(`Đã thêm ${blobs.length} trang tài liệu`);
  }

  // ---------------- Main UI Rendering ----------------
  function renderApp() {
    const isScanner = state.currentTab === 'scanner';
    $('tabScanner').hidden = !isScanner;
    $('tabHistory').hidden = isScanner;
    $('navScanner').classList.toggle('active', isScanner);
    $('navHistory').classList.toggle('active', !isScanner);

    // Header subtitle & reset button
    if (isScanner) {
      $('headerSubtitle').textContent = state.pages.length
        ? `by Miumiugaugau • Đang soạn ${state.pages.length} trang A4`
        : 'by Miumiugaugau • v1.2.1';
    } else {
      $('headerSubtitle').textContent = `by Miumiugaugau • ${state.savedPdfs.length} tài liệu`;
    }
    $('resetWorkspaceBtn').hidden = !(isScanner && state.pages.length > 0);

    // Tab badges
    const bScan = $('badgeScanner');
    bScan.hidden = state.pages.length === 0;
    bScan.textContent = String(state.pages.length);

    const bHist = $('badgeHistory');
    bHist.hidden = state.savedPdfs.length === 0;
    bHist.textContent = String(state.savedPdfs.length);

    // Scanner tab content
    const hasPages = state.pages.length > 0;
    $('emptyScannerState').hidden = hasPages;
    $('workspaceState').hidden = !hasPages;

    if (hasPages) {
      $('exportCtaLabel').textContent = `Xuất PDF A4 (${state.pages.length} trang)`;
      renderPagesGrid();
    }

    if (!isScanner) {
      renderHistoryTab();
    }
  }

  function renderPagesGrid() {
    const grid = $('pagesGrid');
    grid.innerHTML = '';

    state.pages.forEach((page, idx) => {
      const card = document.createElement('div');
      card.className = 'page-card';

      const tags = [];
      if (!DocSnapEngine.isFullCrop(page.cropRect)) tags.push('Đã cắt');
      if (page.filter !== 'original') tags.push(FILTER_LABELS[page.filter]);

      const stage = document.createElement('div');
      stage.className = 'page-thumb-stage';
      stage.onclick = () => openPageEditor(page.id);

      const img = document.createElement('img');
      img.src = page.thumbUrl;
      img.alt = `Trang ${idx + 1}`;
      stage.appendChild(img);

      const numBadge = document.createElement('div');
      numBadge.className = 'page-num-badge';
      numBadge.textContent = String(idx + 1);
      stage.appendChild(numBadge);

      if (tags.length) {
        const tagEl = document.createElement('div');
        tagEl.className = 'page-status-tag';
        tagEl.textContent = tags.join(' • ');
        stage.appendChild(tagEl);
      }

      const actions = document.createElement('div');
      actions.className = 'page-card-actions';

      const btnCrop = createCardBtn('✂', 'Cắt & Lọc', 'primary', () => openPageEditor(page.id));
      const btnRot = createCardBtn('↻', 'Xoay 90°', '', async () => {
        page.rotationDegrees = (page.rotationDegrees + 90) % 360;
        page.cropRect = DocSnapEngine.rotateCropRect90CW(page.cropRect);
        if (page.thumbUrl) URL.revokeObjectURL(page.thumbUrl);
        page.thumbUrl = await buildPageThumbUrl(page);
        renderPagesGrid();
      });
      const btnLeft = createCardBtn('‹', 'Lùi', '', () => movePage(idx, -1));
      btnLeft.disabled = idx === 0;
      const btnRight = createCardBtn('›', 'Tiến', '', () => movePage(idx, 1));
      btnRight.disabled = idx === state.pages.length - 1;
      const btnDel = createCardBtn('✕', 'Xóa trang', 'danger', () => {
        if (page.thumbUrl) URL.revokeObjectURL(page.thumbUrl);
        state.pages.splice(idx, 1);
        renderApp();
      });

      actions.append(btnCrop, btnRot, btnLeft, btnRight, btnDel);
      card.append(stage, actions);
      grid.appendChild(card);
    });
  }

  function createCardBtn(symbol, title, extraClass, onClick) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = `card-icon-btn ${extraClass || ''}`.trim();
    b.title = title;
    b.textContent = symbol;
    b.onclick = onClick;
    return b;
  }

  function movePage(index, delta) {
    const target = index + delta;
    if (target < 0 || target >= state.pages.length) return;
    const [item] = state.pages.splice(index, 1);
    state.pages.splice(target, 0, item);
    renderPagesGrid();
  }

  // ---------------- History Library Rendering ----------------
  async function loadSavedPdfs() {
    try {
      state.savedPdfs = await dbListPdfs();
    } catch (e) {
      console.error(e);
      state.savedPdfs = [];
    }
    renderApp();
  }

  function renderHistoryTab() {
    const empty = state.savedPdfs.length === 0;
    if (empty) {
      state.isSelectionMode = false;
      state.selectedPdfIds.clear();
    } else {
      const validIds = new Set(state.savedPdfs.map((r) => r.id));
      for (const id of Array.from(state.selectedPdfIds)) {
        if (!validIds.has(id)) state.selectedPdfIds.delete(id);
      }
    }

    // History toolbar visibility
    $('btnToggleSelectMode').hidden = empty;
    $('btnDeleteAllPdfs').hidden = empty;
    $('historyNormalActions').hidden = state.isSelectionMode;
    $('historySelectActions').hidden = !state.isSelectionMode;
    if (state.isSelectionMode) {
      const allSelected = state.savedPdfs.length > 0 && state.selectedPdfIds.size === state.savedPdfs.length;
      $('btnSelectAllPdfs').textContent = allSelected ? 'Bỏ chọn' : 'Tất cả';
      $('btnDeleteSelectedPdfs').textContent = `Xóa (${state.selectedPdfIds.size})`;
      $('btnDeleteSelectedPdfs').disabled = state.selectedPdfIds.size === 0;
    }

    $('emptyHistoryState').hidden = !empty;
    $('historyListContainer').hidden = empty;
    if (empty) return;

    const totalBytes = state.savedPdfs.reduce((acc, it) => acc + (it.sizeBytes || 0), 0);
    $('historySummaryBar').innerHTML =
      `<span>${state.savedPdfs.length} tài liệu PDF A4</span>` +
      `<span>Tổng ${formatBytes(totalBytes)} • 1 bản duy nhất</span>`;

    const list = $('historyList');
    list.innerHTML = '';

    state.savedPdfs.forEach((rec) => {
      const isSelected = state.selectedPdfIds.has(rec.id);
      const card = document.createElement('div');
      card.className = `pdf-card${isSelected ? ' selected' : ''}`;

      let thumbUrl = state.savedThumbUrls.get(rec.id);
      if (!thumbUrl && rec.thumbBuffer) {
        thumbUrl = URL.createObjectURL(new Blob([rec.thumbBuffer], { type: 'image/jpeg' }));
        state.savedThumbUrls.set(rec.id, thumbUrl);
      }

      const toggleSelect = () => {
        if (state.selectedPdfIds.has(rec.id)) state.selectedPdfIds.delete(rec.id);
        else state.selectedPdfIds.add(rec.id);
        renderHistoryTab();
      };

      const top = document.createElement('div');
      top.className = 'pdf-card-top';
      top.onclick = () => (state.isSelectionMode ? toggleSelect() : openPdfPreview(rec));

      if (state.isSelectionMode) {
        const cb = document.createElement('input');
        cb.type = 'checkbox';
        cb.className = 'pdf-checkbox';
        cb.checked = isSelected;
        cb.onclick = (e) => {
          e.stopPropagation();
          toggleSelect();
        };
        top.appendChild(cb);
      }

      const thumbDiv = document.createElement('div');
      thumbDiv.className = 'pdf-thumb';
      if (thumbUrl) {
        const im = document.createElement('img');
        im.src = thumbUrl;
        im.alt = rec.name;
        thumbDiv.appendChild(im);
      } else {
        thumbDiv.textContent = 'PDF';
      }

      const info = document.createElement('div');
      info.className = 'pdf-info';
      const titleEl = document.createElement('strong');
      titleEl.textContent = rec.name;
      const badges = document.createElement('div');
      badges.className = 'pdf-badges';
      const pill = document.createElement('span');
      pill.className = 'pdf-page-pill';
      pill.textContent = `${rec.pageCount} trang A4`;
      const sizeSpan = document.createElement('span');
      sizeSpan.textContent = formatBytes(rec.sizeBytes);
      badges.append(pill, sizeSpan);

      const dateEl = document.createElement('div');
      dateEl.className = 'pdf-date';
      dateEl.textContent = formatDate(rec.createdAt);

      info.append(titleEl, badges, dateEl);
      top.append(thumbDiv, info);
      card.appendChild(top);

      if (!state.isSelectionMode) {
        const actRow = document.createElement('div');
        actRow.className = 'pdf-card-actions';

        const bView = document.createElement('button');
        bView.className = 'text-action-btn';
        bView.textContent = '👁 Xem';
        bView.onclick = () => openPdfPreview(rec);

        const bShare = document.createElement('button');
        bShare.className = 'text-action-btn';
        bShare.textContent = '📤 Chia sẻ';
        bShare.onclick = () => sharePdfRecord(rec);

        const bDown = document.createElement('button');
        bDown.className = 'text-action-btn';
        bDown.textContent = '⬇ Lưu';
        bDown.onclick = () => downloadPdfRecord(rec);

        const rightBtns = document.createElement('div');
        const bRen = createCardBtn('✎', 'Đổi tên', '', () => promptRenamePdf(rec));
        const bDel = createCardBtn('🗑', 'Xóa file', 'danger', () => promptDeletePdf(rec));
        rightBtns.append(bRen, bDel);

        actRow.append(bView, bShare, bDown, rightBtns);
        card.appendChild(actRow);
      }

      list.appendChild(card);
    });
  }

  function promptDeleteSelectedPdfs() {
    const ids = Array.from(state.selectedPdfIds);
    if (!ids.length) return;
    showModal({
      title: `Xóa ${ids.length} file đã chọn?`,
      bodyHtml: `Bạn có chắc muốn xóa <strong>${ids.length}</strong> file PDF đã chọn khỏi kho lưu trữ trên máy?`,
      actions: [
        { label: 'Hủy', className: 'btn-outline' },
        {
          label: 'Xóa',
          className: 'btn-danger',
          onClick: async () => {
            ids.forEach((id) => {
              const u = state.savedThumbUrls.get(id);
              if (u) { URL.revokeObjectURL(u); state.savedThumbUrls.delete(id); }
            });
            await dbDeletePdfs(ids);
            state.selectedPdfIds.clear();
            state.isSelectionMode = false;
            await loadSavedPdfs();
            showToast(`Đã xóa ${ids.length} file PDF`);
          }
        }
      ]
    });
  }

  function promptDeleteAllPdfs() {
    const total = state.savedPdfs.length;
    if (!total) return;
    const ids = state.savedPdfs.map((r) => r.id);
    showModal({
      title: `Xóa tất cả ${total} file PDF?`,
      bodyHtml: `Toàn bộ <strong>${total}</strong> file PDF trong mục Tài liệu sẽ bị xóa khỏi thiết bị. Hành động này không thể hoàn tác.`,
      actions: [
        { label: 'Hủy', className: 'btn-outline' },
        {
          label: 'Xóa tất cả',
          className: 'btn-danger',
          onClick: async () => {
            ids.forEach((id) => {
              const u = state.savedThumbUrls.get(id);
              if (u) { URL.revokeObjectURL(u); state.savedThumbUrls.delete(id); }
            });
            await dbDeletePdfs(ids);
            state.selectedPdfIds.clear();
            state.isSelectionMode = false;
            await loadSavedPdfs();
            showToast(`Đã xóa ${total} file PDF`);
          }
        }
      ]
    });
  }

  async function importPdfFiles(files) {
    if (!files || !files.length) return;
    showToast(`Đang nhập ${files.length} file PDF...`, 0);
    let importedCount = 0;

    for (const file of files) {
      try {
        const pdfBuffer = await file.arrayBuffer();
        const pageCount = DocSnapEngine.estimatePdfPageCount(pdfBuffer);
        const jpegs = DocSnapEngine.extractJpegBlobsFromPdfBuffer(pdfBuffer);
        let thumbBuffer = null;
        if (jpegs.length > 0) {
          try {
            const firstImg = await DocSnapEngine.loadImageFromBlobOrUrl(jpegs[0]);
            const thumbCanvas = DocSnapEngine.renderProcessedCanvas(firstImg, {
              rotationDegrees: 0,
              cropRect: { left: 0, top: 0, right: 1, bottom: 1 },
              filter: 'original',
              maxSide: 280
            });
            const thumbBlob = await new Promise((res) => thumbCanvas.toBlob(res, 'image/jpeg', 0.78));
            thumbCanvas.width = 1;
            thumbCanvas.height = 1;
            if (thumbBlob) thumbBuffer = await thumbBlob.arrayBuffer();
          } catch (_e) {
            // Leave thumbBuffer null if preview image cannot be decoded
          }
        }

        const safeName = sanitizeFileName(file.name.replace(/\.pdf$/i, '')) + '.pdf';
        const record = {
          id: `pdf_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`,
          name: safeName,
          createdAt: file.lastModified || Date.now(),
          sizeBytes: pdfBuffer.byteLength,
          pageCount,
          pdfBuffer,
          thumbBuffer
        };
        await dbSavePdf(record);
        importedCount++;
      } catch (err) {
        console.error(err);
      }
    }

    state.currentTab = 'history';
    await loadSavedPdfs();
    showToast(importedCount ? `Đã nhập ${importedCount} file PDF vào mục Tài liệu` : 'Không thể nhập file PDF đã chọn');
  }

  function promptRenamePdf(rec) {
    const currentBase = rec.name.replace(/\.pdf$/i, '');
    showModal({
      title: 'Đổi tên file PDF',
      bodyHtml: `
        <div class="input-suffix-wrap" style="margin-top:8px">
          <input id="renameModalInput" type="text" value="${currentBase.replace(/"/g, '&quot;')}" />
          <span class="input-suffix">.pdf</span>
        </div>
      `,
      actions: [
        { label: 'Hủy', className: 'btn-outline' },
        {
          label: 'Lưu',
          className: 'btn-primary',
          onClick: async () => {
            const val = ($('renameModalInput').value || '').trim();
            if (!val) return false;
            rec.name = `${sanitizeFileName(val).replace(/\.pdf$/i, '')}.pdf`;
            await dbSavePdf(rec);
            await loadSavedPdfs();
            showToast('Đã đổi tên file PDF');
          }
        }
      ]
    });
  }

  function promptDeletePdf(rec) {
    showModal({
      title: 'Xóa file PDF?',
      bodyHtml: `Bạn có chắc muốn xóa <strong>${rec.name.replace(/</g, '&lt;')}</strong> khỏi kho lưu trữ trên máy?`,
      actions: [
        { label: 'Hủy', className: 'btn-outline' },
        {
          label: 'Xóa',
          className: 'btn-primary',
          onClick: async () => {
            const u = state.savedThumbUrls.get(rec.id);
            if (u) { URL.revokeObjectURL(u); state.savedThumbUrls.delete(rec.id); }
            await dbDeletePdf(rec.id);
            await loadSavedPdfs();
            showToast('Đã xóa file PDF');
          }
        }
      ]
    });
  }

  // ---------------- Crop & Filter Editor ----------------
  async function openPageEditor(pageId) {
    const page = state.pages.find((p) => p.id === pageId);
    if (!page) return;

    const ed = state.editor;
    ed.pageId = page.id;
    ed.rotationDegrees = page.rotationDegrees;
    ed.cropRect = { ...page.cropRect };
    ed.filter = page.filter;
    ed.sourceImg = await DocSnapEngine.loadImageFromBlobOrUrl(page.blob);

    $('editorOverlay').hidden = false;
    syncEditorFilterButtons();
    rebuildEditorImageCanvas();
  }

  function closePageEditor() {
    state.editor.sourceImg = null;
    state.editor.baseRotatedCanvas = null;
    state.editor.pageId = null;
    $('editorOverlay').hidden = true;
  }

  function syncEditorFilterButtons() {
    document.querySelectorAll('.filter-chip').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.filter === state.editor.filter);
    });
  }

  function rebuildEditorImageCanvas() {
    const ed = state.editor;
    if (!ed.sourceImg) return;

    const processed = DocSnapEngine.renderProcessedCanvas(ed.sourceImg, {
      rotationDegrees: ed.rotationDegrees,
      cropRect: { left: 0, top: 0, right: 1, bottom: 1 },
      filter: ed.filter,
      maxSide: 1280
    });

    const stageRect = $('editorStage').getBoundingClientRect();
    const maxW = Math.max(120, stageRect.width - 28);
    const maxH = Math.max(120, stageRect.height - 28);
    const aspect = processed.width / processed.height;

    let dispW, dispH;
    if (maxW / maxH > aspect) {
      dispH = maxH;
      dispW = dispH * aspect;
    } else {
      dispW = maxW;
      dispH = dispW / aspect;
    }

    const wrap = $('editorCanvasWrap');
    wrap.style.width = `${Math.round(dispW)}px`;
    wrap.style.height = `${Math.round(dispH)}px`;

    const imgCanvas = $('editorImageCanvas');
    imgCanvas.width = processed.width;
    imgCanvas.height = processed.height;
    imgCanvas.getContext('2d').drawImage(processed, 0, 0);
    processed.width = 1;
    processed.height = 1;

    const cropCanvas = $('editorCropCanvas');
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    cropCanvas.width = Math.round(dispW * dpr);
    cropCanvas.height = Math.round(dispH * dpr);

    drawEditorCropOverlay();
  }

  function drawEditorCropOverlay() {
    const cropCanvas = $('editorCropCanvas');
    const ctx = cropCanvas.getContext('2d');
    const w = cropCanvas.width;
    const h = cropCanvas.height;
    const dpr = w / Math.max(1, cropCanvas.clientWidth);

    ctx.clearRect(0, 0, w, h);
    const { left, top, right, bottom } = state.editor.cropRect;
    const l = left * w;
    const t = top * h;
    const r = right * w;
    const b = bottom * h;
    const cw = Math.max(1, r - l);
    const ch = Math.max(1, b - t);

    // Darken outside crop box
    ctx.fillStyle = 'rgba(0, 0, 0, 0.58)';
    ctx.fillRect(0, 0, w, t);
    ctx.fillRect(0, b, w, h - b);
    ctx.fillRect(0, t, l, ch);
    ctx.fillRect(r, t, w - r, ch);

    // 3x3 alignment grid
    ctx.strokeStyle = 'rgba(255, 255, 255, 0.28)';
    ctx.lineWidth = 1 * dpr;
    ctx.beginPath();
    for (let step = 1; step <= 2; step++) {
      const gx = l + cw * (step / 3);
      const gy = t + ch * (step / 3);
      ctx.moveTo(gx, t); ctx.lineTo(gx, b);
      ctx.moveTo(l, gy); ctx.lineTo(r, gy);
    }
    ctx.stroke();

    // Crop border
    ctx.strokeStyle = '#2DD4BF';
    ctx.lineWidth = 2.5 * dpr;
    ctx.strokeRect(l, t, cw, ch);

    // Rounded edge-grip pill bars on the 4 straight sides
    const pillLong = 30 * dpr;
    const pillThick = 5.5 * dpr;
    const midX = (l + r) * 0.5;
    const midY = (t + b) * 0.5;
    function drawEdgePill(cx, cy, horizontal) {
      const pw = horizontal ? pillLong : pillThick;
      const ph = horizontal ? pillThick : pillLong;
      const px = cx - pw / 2;
      const py = cy - ph / 2;
      const rr = pillThick / 2;
      ctx.beginPath();
      if (ctx.roundRect) {
        ctx.roundRect(px, py, pw, ph, rr);
      } else {
        ctx.rect(px, py, pw, ph);
      }
      ctx.fillStyle = '#FFFFFF';
      ctx.fill();
      ctx.strokeStyle = '#0F766E';
      ctx.lineWidth = 1.2 * dpr;
      ctx.stroke();
    }
    drawEdgePill(midX, t, true);
    drawEdgePill(midX, b, true);
    drawEdgePill(l, midY, false);
    drawEdgePill(r, midY, false);

    // 4 corner handles
    const radius = 10.5 * dpr;
    const corners = [[l, t], [r, t], [l, b], [r, b]];
    corners.forEach(([cx, cy]) => {
      ctx.beginPath();
      ctx.arc(cx, cy, radius, 0, Math.PI * 2);
      ctx.fillStyle = '#FFFFFF';
      ctx.fill();

      ctx.beginPath();
      ctx.arc(cx, cy, radius - 3 * dpr, 0, Math.PI * 2);
      ctx.fillStyle = '#0F766E';
      ctx.fill();
    });
  }

  function setupEditorDragGestures() {
    const canvas = $('editorCropCanvas');

    canvas.addEventListener('pointerdown', (e) => {
      const rect = canvas.getBoundingClientRect();
      const px = e.clientX - rect.left;
      const py = e.clientY - rect.top;
      const w = Math.max(1, rect.width);
      const h = Math.max(1, rect.height);

      const cr = state.editor.cropRect;
      const lx = cr.left * w, rx = cr.right * w, ty = cr.top * h, by = cr.bottom * h;
      const thresh = 36;

      const corners = [
        ['tl', lx, ty],
        ['tr', rx, ty],
        ['bl', lx, by],
        ['br', rx, by]
      ];
      let best = null;
      let bestDist = Infinity;
      for (const [name, cx, cy] of corners) {
        const dist = Math.hypot(px - cx, py - cy);
        if (dist < bestDist) {
          bestDist = dist;
          best = name;
        }
      }

      let target = null;
      if (bestDist <= thresh * 1.35) {
        target = best;
      } else if (Math.abs(px - lx) <= thresh && py >= ty && py <= by) {
        target = 'l';
      } else if (Math.abs(px - rx) <= thresh && py >= ty && py <= by) {
        target = 'r';
      } else if (Math.abs(py - ty) <= thresh && px >= lx && px <= rx) {
        target = 't';
      } else if (Math.abs(py - by) <= thresh && px >= lx && px <= rx) {
        target = 'b';
      }

      if (!target) return;
      canvas.setPointerCapture(e.pointerId);
      state.editor.dragTarget = target;
      state.editor.dragStartPt = { x: px, y: py };
      state.editor.dragStartRect = { ...cr };
    });

    canvas.addEventListener('pointermove', (e) => {
      const ed = state.editor;
      if (!ed.dragTarget || !ed.dragStartPt || !ed.dragStartRect) return;
      const rect = canvas.getBoundingClientRect();
      const w = Math.max(1, rect.width);
      const h = Math.max(1, rect.height);
      const dx = (e.clientX - rect.left - ed.dragStartPt.x) / w;
      const dy = (e.clientY - rect.top - ed.dragStartPt.y) / h;

      const s = ed.dragStartRect;
      const minGap = 0.08;
      let { left, top, right, bottom } = ed.cropRect;

      switch (ed.dragTarget) {
        case 'tl':
          left = Math.min(s.right - minGap, Math.max(0, s.left + dx));
          top = Math.min(s.bottom - minGap, Math.max(0, s.top + dy));
          break;
        case 'tr':
          right = Math.max(s.left + minGap, Math.min(1, s.right + dx));
          top = Math.min(s.bottom - minGap, Math.max(0, s.top + dy));
          break;
        case 'bl':
          left = Math.min(s.right - minGap, Math.max(0, s.left + dx));
          bottom = Math.max(s.top + minGap, Math.min(1, s.bottom + dy));
          break;
        case 'br':
          right = Math.max(s.left + minGap, Math.min(1, s.right + dx));
          bottom = Math.max(s.top + minGap, Math.min(1, s.bottom + dy));
          break;
        case 'l':
          left = Math.min(s.right - minGap, Math.max(0, s.left + dx));
          break;
        case 'r':
          right = Math.max(s.left + minGap, Math.min(1, s.right + dx));
          break;
        case 't':
          top = Math.min(s.bottom - minGap, Math.max(0, s.top + dy));
          break;
        case 'b':
          bottom = Math.max(s.top + minGap, Math.min(1, s.bottom + dy));
          break;
      }

      ed.cropRect = { left, top, right, bottom };
      drawEditorCropOverlay();
    });

    const endDrag = () => {
      state.editor.dragTarget = null;
      state.editor.dragStartPt = null;
      state.editor.dragStartRect = null;
    };
    canvas.addEventListener('pointerup', endDrag);
    canvas.addEventListener('pointercancel', endDrag);
  }

  // ---------------- Live Continuous Camera ----------------
  async function openLiveCamera() {
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      $('cameraInput').click();
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          facingMode: { ideal: 'environment' },
          width: { ideal: 3840 },
          height: { ideal: 2160 }
        },
        audio: false
      });
      state.liveStream = stream;
      state.liveSnapCount = 0;
      $('liveCountTitle').textContent = 'Quét nhanh (0 trang)';
      const video = $('liveVideo');
      video.srcObject = stream;
      $('liveCameraOverlay').hidden = false;
    } catch (_err) {
      // Fallback seamlessly to system camera input
      $('cameraInput').click();
    }
  }

  function closeLiveCamera() {
    if (state.liveStream) {
      state.liveStream.getTracks().forEach((t) => t.stop());
      state.liveStream = null;
    }
    $('liveVideo').srcObject = null;
    $('liveCameraOverlay').hidden = true;
    renderApp();
  }

  async function captureLiveFrame() {
    const video = $('liveVideo');
    if (!video.videoWidth || !video.videoHeight) return;

    const c = document.createElement('canvas');
    c.width = video.videoWidth;
    c.height = video.videoHeight;
    c.getContext('2d').drawImage(video, 0, 0);

    const blob = await new Promise((r) => c.toBlob(r, 'image/jpeg', 0.93));
    c.width = 1;
    c.height = 1;
    if (!blob) return;

    state.liveSnapCount++;
    $('liveCountTitle').textContent = `Quét nhanh (${state.liveSnapCount} trang)`;
    await addImageBlobs([blob]);
  }

  // ---------------- PDF Generation, Preview & Share ----------------
  async function runGeneratePdf() {
    if (!state.pages.length || state.isGenerating) return;
    state.isGenerating = true;
    const btn = $('btnConfirmGenerate');
    const txt = $('btnConfirmGenerateText');
    btn.disabled = true;

    try {
      const rawName = sanitizeFileName($('pdfFileNameInput').value);
      const finalName = rawName.toLowerCase().endsWith('.pdf') ? rawName : `${rawName}.pdf`;

      const { pdfBlob, thumbnailBlob } = await DocSnapEngine.generateA4PdfPackage(
        state.pages,
        {
          marginPt: state.marginPt,
          quality: state.quality,
          autoLandscape: state.autoLandscape
        },
        (cur, total) => {
          txt.textContent = `Đang nén trang ${cur}/${total}...`;
        }
      );

      const pdfBuffer = await pdfBlob.arrayBuffer();
      const thumbBuffer = thumbnailBlob ? await thumbnailBlob.arrayBuffer() : null;

      // Save ONLY 1 copy of pdfBuffer + lightweight cover thumbnail (saves ~45% IndexedDB quota!)
      const record = {
        id: `pdf_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`,
        name: finalName,
        createdAt: Date.now(),
        sizeBytes: pdfBuffer.byteLength,
        pageCount: state.pages.length,
        pdfBuffer,
        thumbBuffer
      };

      await dbSavePdf(record);
      await loadSavedPdfs();

      $('exportSheetBackdrop').hidden = true;
      openPdfPreview(record);
      showToast(`Đã tạo PDF (${formatBytes(record.sizeBytes)})!`);
    } catch (err) {
      showToast(err.message || 'Lỗi khi tạo file PDF A4.');
    } finally {
      state.isGenerating = false;
      btn.disabled = false;
      txt.textContent = `Tạo PDF A4 (${state.pages.length} trang)`;
    }
  }

  function openPdfPreview(record) {
    closePdfPreview();
    state.activePreviewRecord = record;

    $('previewFileName').textContent = record.name;
    $('previewMetaText').textContent = `${record.pageCount} trang A4 • ${formatBytes(record.sizeBytes)}`;
    $('btnPreviewNewDoc').hidden = state.pages.length === 0;

    const scroll = $('previewPagesScroll');
    scroll.innerHTML = '';

    // Backward-compatible with v1.0 records that had previewBuffers; otherwise extract JPEGs directly from pdfBuffer!
    let previewBlobs = [];
    if (record.previewBuffers && record.previewBuffers.length) {
      previewBlobs = record.previewBuffers.map((buf) => new Blob([buf], { type: 'image/jpeg' }));
    } else if (record.pdfBuffer) {
      previewBlobs = DocSnapEngine.extractJpegBlobsFromPdfBuffer(record.pdfBuffer);
    }

    if (previewBlobs.length > 0) {
      previewBlobs.forEach((blob, idx) => {
        const url = URL.createObjectURL(blob);
        state.activePreviewUrls.push(url);

        const item = document.createElement('div');
        item.className = 'preview-sheet-item';
        const label = document.createElement('span');
        label.textContent = `Trang ${idx + 1} / ${record.pageCount || previewBlobs.length} (Khổ A4)`;
        const img = document.createElement('img');
        img.src = url;
        img.alt = `Trang ${idx + 1}`;
        item.append(label, img);
        scroll.appendChild(item);
      });
    } else if (record.pdfBuffer) {
      // Fallback for imported text-based PDFs without embedded JPEG streams
      const pdfUrl = URL.createObjectURL(new Blob([record.pdfBuffer], { type: 'application/pdf' }));
      state.activePreviewUrls.push(pdfUrl);

      const card = document.createElement('div');
      card.className = 'preview-fallback-card';
      const title = document.createElement('strong');
      title.textContent = 'File PDF dạng văn bản / không chứa ảnh JPEG';
      const desc = document.createElement('p');
      desc.textContent = 'Bấm nút bên dưới để mở xem trực tiếp bằng trình đọc PDF của điện thoại hoặc lưu/chia sẻ file.';
      const openBtn = document.createElement('button');
      openBtn.type = 'button';
      openBtn.className = 'btn btn-primary';
      openBtn.textContent = 'Mở PDF trong trình duyệt';
      openBtn.onclick = () => window.open(pdfUrl, '_blank', 'noopener');
      card.append(title, desc, openBtn);
      scroll.appendChild(card);
    }

    $('pdfPreviewOverlay').hidden = false;
  }

  function closePdfPreview() {
    state.activePreviewUrls.forEach((u) => URL.revokeObjectURL(u));
    state.activePreviewUrls = [];
    state.activePreviewRecord = null;
    $('pdfPreviewOverlay').hidden = true;
  }

  async function sharePdfRecord(record) {
    if (!record || !record.pdfBuffer) return;
    const blob = new Blob([record.pdfBuffer], { type: 'application/pdf' });
    const file = new File([blob], record.name, { type: 'application/pdf' });

    if (navigator.canShare && navigator.canShare({ files: [file] })) {
      try {
        await navigator.share({
          files: [file],
          title: record.name
        });
        return;
      } catch (err) {
        if (err && err.name === 'AbortError') return;
      }
    }
    downloadPdfRecord(record);
  }

  function downloadPdfRecord(record) {
    if (!record || !record.pdfBuffer) return;
    const blob = new Blob([record.pdfBuffer], { type: 'application/pdf' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = record.name;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 5000);
    showToast('Đang tải file PDF về máy...');
  }

  // ---------------- PWA Installation & Service Worker ----------------
  function setupInstallSupport() {
    const isStandalone =
      window.matchMedia('(display-mode: standalone)').matches ||
      window.navigator.standalone === true;

    if (isStandalone) return;

    const isIos = /iphone|ipad|ipod/i.test(navigator.userAgent);
    const installBtn = $('installAppBtn');

    if (isIos) {
      installBtn.hidden = false;
    }

    window.addEventListener('beforeinstallprompt', (e) => {
      e.preventDefault();
      state.deferredInstallPrompt = e;
      installBtn.hidden = false;
    });

    window.addEventListener('appinstalled', () => {
      state.deferredInstallPrompt = null;
      installBtn.hidden = true;
      showToast('Đã cài đặt DocSnap A4 ra màn hình chính!');
    });

    installBtn.onclick = async () => {
      if (state.deferredInstallPrompt) {
        state.deferredInstallPrompt.prompt();
        await state.deferredInstallPrompt.userChoice;
        state.deferredInstallPrompt = null;
      } else {
        showModal({
          title: 'Cài DocSnap A4 lên iPhone / Android',
          bodyHtml: `
            <p style="margin:0 0 10px"><strong>Trên iPhone / iPad (Safari):</strong><br/>
            1. Bấm nút <strong>Chia sẻ (biểu tượng ô vuông có mũi tên lên ⬆️)</strong> ở thanh dưới Safari.<br/>
            2. Chọn <strong>"Thêm vào MH chính" (Add to Home Screen)</strong> → bấm <strong>Thêm</strong>.</p>
            <p style="margin:0"><strong>Trên Android (Chrome):</strong><br/>
            Bấm dấu <strong>⋮</strong> góc trên phải → chọn <strong>"Cài đặt ứng dụng"</strong>.<br/><br/>
            <em>Sau khi cài 1 lần, ứng dụng chạy vĩnh viễn và Offline 100% không cần mạng!</em></p>
          `,
          actions: [{ label: 'Đã hiểu', className: 'btn-primary' }]
        });
      }
    };
  }

  function registerOfflineServiceWorker() {
    if ('serviceWorker' in navigator) {
      const hadController = Boolean(navigator.serviceWorker.controller);
      navigator.serviceWorker.addEventListener('controllerchange', () => {
        if (hadController) {
          showToast('Đã cập nhật DocSnap A4 v1.2.1 (dữ liệu cũ vẫn giữ nguyên)');
        }
      });
      window.addEventListener('load', () => {
        navigator.serviceWorker.register('./sw.js').catch(() => {});
      });
    }
  }

  // ---------------- Wire Event Listeners ----------------
  function initEvents() {
    $('navScanner').onclick = () => {
      state.currentTab = 'scanner';
      state.isSelectionMode = false;
      state.selectedPdfIds.clear();
      renderApp();
    };
    $('navHistory').onclick = () => { state.currentTab = 'history'; loadSavedPdfs(); };
    $('btnHistoryGoScan').onclick = () => { state.currentTab = 'scanner'; renderApp(); };

    // History toolbar: Import PDF, Multi-select & Bulk Delete
    const triggerImportPdf = () => $('importPdfInput').click();
    $('btnImportPdf').onclick = triggerImportPdf;
    $('btnEmptyImportPdf').onclick = triggerImportPdf;
    $('importPdfInput').onchange = async (e) => {
      const files = Array.from(e.target.files || []);
      e.target.value = '';
      await importPdfFiles(files);
    };
    $('btnToggleSelectMode').onclick = () => {
      state.isSelectionMode = true;
      state.selectedPdfIds.clear();
      renderHistoryTab();
    };
    $('btnCancelSelectMode').onclick = () => {
      state.isSelectionMode = false;
      state.selectedPdfIds.clear();
      renderHistoryTab();
    };
    $('btnSelectAllPdfs').onclick = () => {
      const allSelected = state.savedPdfs.length > 0 && state.selectedPdfIds.size === state.savedPdfs.length;
      if (allSelected) {
        state.selectedPdfIds.clear();
      } else {
        state.savedPdfs.forEach((r) => state.selectedPdfIds.add(r.id));
      }
      renderHistoryTab();
    };
    $('btnDeleteSelectedPdfs').onclick = promptDeleteSelectedPdfs;
    $('btnDeleteAllPdfs').onclick = promptDeleteAllPdfs;

    // Capture methods
    const triggerCamera = () => $('cameraInput').click();
    const triggerGallery = () => $('galleryInput').click();

    $('btnHeroCamera').onclick = triggerCamera;
    $('btnAddCamera').onclick = triggerCamera;
    $('btnHeroGallery').onclick = triggerGallery;
    $('btnAddGallery').onclick = triggerGallery;
    $('btnHeroLiveScan').onclick = openLiveCamera;
    $('btnAddLive').onclick = openLiveCamera;

    $('cameraInput').onchange = async (e) => {
      const files = Array.from(e.target.files || []);
      e.target.value = '';
      await addImageBlobs(files);
    };

    $('galleryInput').onchange = async (e) => {
      const files = Array.from(e.target.files || []);
      e.target.value = '';
      await addImageBlobs(files);
    };

    // Live camera controls
    $('btnLiveClose').onclick = closeLiveCamera;
    $('btnLiveDone').onclick = closeLiveCamera;
    $('btnLiveShutter').onclick = captureLiveFrame;

    // Reset workspace confirmation (NO accidental deletion!)
    $('resetWorkspaceBtn').onclick = () => {
      showModal({
        title: 'Bắt đầu tài liệu mới?',
        bodyHtml: `Bỏ ${state.pages.length} trang đang soạn hiện tại để tạo bản mới? (Các file PDF đã lưu trong mục Tài liệu không bị ảnh hưởng).`,
        actions: [
          { label: 'Hủy', className: 'btn-outline' },
          {
            label: 'Làm mới',
            className: 'btn-primary',
            onClick: () => {
              state.pages.forEach((p) => { if (p.thumbUrl) URL.revokeObjectURL(p.thumbUrl); });
              state.pages = [];
              renderApp();
            }
          }
        ]
      });
    };

    // Export sheet
    $('btnOpenExportSheet').onclick = () => {
      $('pdfFileNameInput').value = defaultPdfBaseName();
      $('btnConfirmGenerateText').textContent = `Tạo PDF A4 (${state.pages.length} trang)`;
      $('exportSheetBackdrop').hidden = false;
    };
    $('btnCancelExport').onclick = () => {
      if (!state.isGenerating) $('exportSheetBackdrop').hidden = true;
    };
    $('exportSheetBackdrop').onclick = (e) => {
      if (e.target === $('exportSheetBackdrop') && !state.isGenerating) {
        $('exportSheetBackdrop').hidden = true;
      }
    };

    document.querySelectorAll('.quality-btn').forEach((btn) => {
      btn.onclick = () => {
        state.quality = btn.dataset.quality;
        document.querySelectorAll('.quality-btn').forEach((b) => {
          b.classList.toggle('active', b.dataset.quality === state.quality);
        });
      };
    });

    $('marginBtn20').onclick = () => {
      state.marginPt = 20;
      $('marginBtn20').classList.add('active');
      $('marginBtn0').classList.remove('active');
    };
    $('marginBtn0').onclick = () => {
      state.marginPt = 0;
      $('marginBtn0').classList.add('active');
      $('marginBtn20').classList.remove('active');
    };
    $('autoLandscapeToggle').onchange = (e) => {
      state.autoLandscape = e.target.checked;
    };
    $('btnConfirmGenerate').onclick = runGeneratePdf;

    // Editor controls
    $('btnEditorClose').onclick = closePageEditor;
    $('btnEditorRotate').onclick = () => {
      state.editor.rotationDegrees = (state.editor.rotationDegrees + 90) % 360;
      state.editor.cropRect = DocSnapEngine.rotateCropRect90CW(state.editor.cropRect);
      rebuildEditorImageCanvas();
    };
    $('btnEditorAutoCrop').onclick = () => {
      if (!state.editor.sourceImg) return;
      let detected = DocSnapEngine.detectDocumentBounds(state.editor.sourceImg);
      const steps = (((state.editor.rotationDegrees % 360) + 360) % 360) / 90;
      for (let i = 0; i < steps; i++) {
        detected = DocSnapEngine.rotateCropRect90CW(detected);
      }
      state.editor.cropRect = detected;
      drawEditorCropOverlay();
      showToast('Đã tự động căn viền giấy');
    };
    $('btnEditorReset').onclick = () => {
      state.editor.cropRect = { left: 0, top: 0, right: 1, bottom: 1 };
      state.editor.filter = 'original';
      syncEditorFilterButtons();
      rebuildEditorImageCanvas();
    };
    document.querySelectorAll('.filter-chip').forEach((chip) => {
      chip.onclick = () => {
        state.editor.filter = chip.dataset.filter;
        syncEditorFilterButtons();
        rebuildEditorImageCanvas();
      };
    });
    $('btnEditorSave').onclick = async () => {
      const page = state.pages.find((p) => p.id === state.editor.pageId);
      if (page) {
        page.rotationDegrees = state.editor.rotationDegrees;
        page.cropRect = { ...state.editor.cropRect };
        page.filter = state.editor.filter;
        if (page.thumbUrl) URL.revokeObjectURL(page.thumbUrl);
        page.thumbUrl = await buildPageThumbUrl(page);
      }
      closePageEditor();
      renderPagesGrid();
    };

    window.addEventListener('resize', () => {
      if (!$('editorOverlay').hidden) {
        rebuildEditorImageCanvas();
      }
    });

    // PDF Preview controls
    $('btnPreviewClose').onclick = closePdfPreview;
    $('btnPreviewNewDoc').onclick = () => {
      closePdfPreview();
      state.pages.forEach((p) => { if (p.thumbUrl) URL.revokeObjectURL(p.thumbUrl); });
      state.pages = [];
      renderApp();
    };
    $('btnPreviewDownload').onclick = () => downloadPdfRecord(state.activePreviewRecord);
    $('btnPreviewShare').onclick = () => sharePdfRecord(state.activePreviewRecord);

    setupEditorDragGestures();
    setupInstallSupport();
    registerOfflineServiceWorker();
  }

  initEvents();
  loadSavedPdfs();
})();
