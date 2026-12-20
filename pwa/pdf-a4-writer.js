/**
 * DocSnap A4 v1.1.0 - Pure-JS Zero-Dependency Image Processor & ISO A4 PDF 1.4 Writer
 * Works 100% offline on iOS Safari, Android Chrome, and Desktop browsers.
 */
(function (global) {
  'use strict';

  // Exact ISO 216 A4 in PostScript points (72 pt/inch): 210mm x 297mm
  const A4_WIDTH_PT = 595.28;
  const A4_HEIGHT_PT = 841.89;

  const QUALITY_PRESETS = {
    light: { label: 'Nhẹ (150 DPI)', maxSide: 1754, jpegQuality: 0.68 },
    standard: { label: 'Tiêu chuẩn (200 DPI)', maxSide: 2339, jpegQuality: 0.76 },
    high: { label: 'Nét cao (300 DPI)', maxSide: 3508, jpegQuality: 0.84 }
  };

  const DEFAULT_PDF_SIDE_PX = QUALITY_PRESETS.standard.maxSide;
  const AUTO_CROP_ANALYSIS_SIDE = 400;

  function isFullCrop(rect) {
    if (!rect) return true;
    return rect.left <= 0.001 && rect.top <= 0.001 && rect.right >= 0.999 && rect.bottom >= 0.999;
  }

  function rotateCropRect90CW(rect) {
    return {
      left: 1 - rect.bottom,
      top: rect.left,
      right: 1 - rect.top,
      bottom: rect.right
    };
  }

  function loadImageFromBlobOrUrl(src) {
    return new Promise((resolve, reject) => {
      const img = new Image();
      let objectUrl = null;
      img.onload = () => {
        if (objectUrl) URL.revokeObjectURL(objectUrl);
        resolve(img);
      };
      img.onerror = (err) => {
        if (objectUrl) URL.revokeObjectURL(objectUrl);
        reject(err || new Error('Không thể đọc dữ liệu ảnh.'));
      };
      if (src instanceof Blob) {
        objectUrl = URL.createObjectURL(src);
        img.src = objectUrl;
      } else {
        img.src = src;
      }
    });
  }

  /**
   * Adaptive Center-vs-Border luminance & saturation 3-pass document edge detector.
   */
  function detectDocumentBounds(img) {
    const origW = img.naturalWidth || img.width;
    const origH = img.naturalHeight || img.height;
    const full = { left: 0, top: 0, right: 1, bottom: 1 };
    if (origW < 40 || origH < 40) return full;

    const scale = Math.min(1, AUTO_CROP_ANALYSIS_SIDE / Math.max(origW, origH));
    const w = Math.max(40, Math.round(origW * scale));
    const h = Math.max(40, Math.round(origH * scale));

    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d', { willReadFrequently: true });
    ctx.drawImage(img, 0, 0, w, h);

    const data = ctx.getImageData(0, 0, w, h).data;
    const total = w * h;
    const lum = new Int16Array(total);
    const sat = new Int16Array(total);

    for (let i = 0; i < total; i++) {
      const off = i * 4;
      const r = data[off];
      const g = data[off + 1];
      const b = data[off + 2];
      lum[i] = ((r * 299 + g * 587 + b * 114) / 1000) | 0;
      sat[i] = Math.max(r, g, b) - Math.min(r, g, b);
    }

    const bx = Math.max(2, Math.floor(w * 0.03));
    const by = Math.max(2, Math.floor(h * 0.03));
    const borderLums = [];
    const borderSats = [];
    let bgRSum = 0, bgGSum = 0, bgBSum = 0, bgCount = 0;

    for (let y = 0; y < h; y++) {
      const rowOff = y * w;
      for (let x = 0; x < w; x++) {
        if (x < bx || x >= w - bx || y < by || y >= h - by) {
          const idx = rowOff + x;
          borderLums.push(lum[idx]);
          borderSats.push(sat[idx]);
          const off = idx * 4;
          bgRSum += data[off];
          bgGSum += data[off + 1];
          bgBSum += data[off + 2];
          bgCount++;
        }
      }
    }
    if (!bgCount) return full;

    borderLums.sort((a, b) => a - b);
    borderSats.sort((a, b) => a - b);
    const bgLumMedian = borderLums[(borderLums.length / 2) | 0];
    const bgSatMedian = borderSats[(borderSats.length / 2) | 0];
    const bgR = (bgRSum / bgCount) | 0;
    const bgG = (bgGSum / bgCount) | 0;
    const bgB = (bgBSum / bgCount) | 0;

    const cx0 = Math.floor(w * 0.32), cx1 = Math.floor(w * 0.68);
    const cy0 = Math.floor(h * 0.32), cy1 = Math.floor(h * 0.68);
    const centerLums = [];
    const centerSats = [];
    for (let y = cy0; y < cy1; y++) {
      const rowOff = y * w;
      for (let x = cx0; x < cx1; x++) {
        const idx = rowOff + x;
        centerLums.push(lum[idx]);
        centerSats.push(sat[idx]);
      }
    }
    if (!centerLums.length) return full;
    centerLums.sort((a, b) => a - b);
    centerSats.sort((a, b) => a - b);
    const paperLum = centerLums[Math.min(centerLums.length - 1, Math.floor(centerLums.length * 0.65))];
    const paperSat = centerSats[(centerSats.length / 2) | 0];

    const isPaper = new Uint8Array(total);
    const paperIsBrighterNeutral = (paperLum > bgLumMedian + 18) && (paperSat + 10 < bgSatMedian || bgSatMedian > 22);

    if (paperIsBrighterNeutral) {
      const lumThresh = Math.round(bgLumMedian + (paperLum - bgLumMedian) * 0.42);
      const satThresh = Math.min(55, Math.max(22, Math.max(paperSat + 18, ((paperSat + bgSatMedian) >> 1) + 4)));
      for (let i = 0; i < total; i++) {
        const neutralEnough = sat[i] <= satThresh;
        const brightEnough = lum[i] >= lumThresh;
        const isDarkInk = lum[i] < lumThresh && sat[i] <= paperSat + 14 && lum[i] < bgLumMedian - 15;
        isPaper[i] = (neutralEnough && brightEnough) || isDarkInk ? 1 : 0;
      }
    } else {
      for (let i = 0; i < total; i++) {
        const off = i * 4;
        const diff = Math.abs(data[off] - bgR) + Math.abs(data[off + 1] - bgG) + Math.abs(data[off + 2] - bgB);
        isPaper[i] = diff > 65 ? 1 : 0;
      }
    }

    const midX0 = Math.floor(w * 0.2), midX1 = Math.floor(w * 0.8);
    const midSpanW = Math.max(1, midX1 - midX0);
    let top1 = 0;
    while (top1 < h) {
      let cnt = 0;
      const rowOff = top1 * w;
      for (let x = midX0; x < midX1; x++) if (isPaper[rowOff + x]) cnt++;
      if (cnt >= midSpanW * 0.45) break;
      top1++;
    }
    let bottom1 = h - 1;
    while (bottom1 > top1) {
      let cnt = 0;
      const rowOff = bottom1 * w;
      for (let x = midX0; x < midX1; x++) if (isPaper[rowOff + x]) cnt++;
      if (cnt >= midSpanW * 0.45) break;
      bottom1--;
    }
    if (bottom1 - top1 < h * 0.2) return full;

    const spanH = Math.max(1, bottom1 - top1 + 1);
    let leftIdx = 0;
    while (leftIdx < w) {
      let cnt = 0;
      for (let y = top1; y <= bottom1; y++) if (isPaper[y * w + leftIdx]) cnt++;
      if (cnt >= spanH * 0.5) break;
      leftIdx++;
    }
    let rightIdx = w - 1;
    while (rightIdx > leftIdx) {
      let cnt = 0;
      for (let y = top1; y <= bottom1; y++) if (isPaper[y * w + rightIdx]) cnt++;
      if (cnt >= spanH * 0.5) break;
      rightIdx--;
    }
    if (rightIdx - leftIdx < w * 0.2) return full;

    const spanW = Math.max(1, rightIdx - leftIdx + 1);
    let topIdx = 0;
    while (topIdx < h) {
      let cnt = 0;
      const rowOff = topIdx * w;
      for (let x = leftIdx; x <= rightIdx; x++) if (isPaper[rowOff + x]) cnt++;
      if (cnt >= spanW * 0.5) break;
      topIdx++;
    }
    let bottomIdx = h - 1;
    while (bottomIdx > topIdx) {
      let cnt = 0;
      const rowOff = bottomIdx * w;
      for (let x = leftIdx; x <= rightIdx; x++) if (isPaper[rowOff + x]) cnt++;
      if (cnt >= spanW * 0.5) break;
      bottomIdx--;
    }
    if (rightIdx <= leftIdx || bottomIdx <= topIdx) return full;

    const pad = 0.008;
    const normLeft = Math.max(0, Math.min(0.9, leftIdx / w - pad));
    const normTop = Math.max(0, Math.min(0.9, topIdx / h - pad));
    const normRight = Math.max(normLeft + 0.1, Math.min(1, (rightIdx + 1) / w + pad));
    const normBottom = Math.max(normTop + 0.1, Math.min(1, (bottomIdx + 1) / h + pad));

    const area = (normRight - normLeft) * (normBottom - normTop);
    if (area < 0.2 || area > 0.95) return full;

    canvas.width = 1;
    canvas.height = 1;
    return { left: normLeft, top: normTop, right: normRight, bottom: normBottom };
  }

  /**
   * Fast pixel-level LUT filter with background whitening for smaller JPEG sizes.
   */
  function applyFilterInPlace(ctx, w, h, filter) {
    if (!filter || filter === 'original') return;

    const imgData = ctx.getImageData(0, 0, w, h);
    const d = imgData.data;
    const lut = new Uint8Array(256);

    if (filter === 'enhanced') {
      const contrast = 1.35;
      const intercept = 128 * (1 - contrast) + 8;
      for (let v = 0; v < 256; v++) {
        let out = Math.max(0, Math.min(255, Math.round(v * contrast + intercept)));
        // Clean near-white paper grain to pure white for much better JPEG compression
        if (out > 228) out = 255;
        lut[v] = out;
      }
      for (let i = 0; i < d.length; i += 4) {
        d[i] = lut[d[i]];
        d[i + 1] = lut[d[i + 1]];
        d[i + 2] = lut[d[i + 2]];
      }
    } else if (filter === 'bw') {
      const contrast = 1.62;
      const intercept = 128 * (1 - contrast) + 12;
      for (let v = 0; v < 256; v++) {
        let out = Math.max(0, Math.min(255, Math.round(v * contrast + intercept)));
        if (out > 208) out = 255;
        else if (out < 38) out = 0;
        lut[v] = out;
      }
      for (let i = 0; i < d.length; i += 4) {
        const gray = ((d[i] * 299 + d[i + 1] * 587 + d[i + 2] * 114) / 1000) | 0;
        const out = lut[gray];
        d[i] = out;
        d[i + 1] = out;
        d[i + 2] = out;
      }
    }

    ctx.putImageData(imgData, 0, 0);
  }

  /**
   * Renders an image rotated, cropped, downscaled to maxSide, and filtered onto a Canvas.
   */
  function renderProcessedCanvas(img, options) {
    const rot = (((options.rotationDegrees || 0) % 360) + 360) % 360;
    const crop = options.cropRect || { left: 0, top: 0, right: 1, bottom: 1 };
    const filter = options.filter || 'original';
    const maxSide = options.maxSide || DEFAULT_PDF_SIDE_PX;

    const srcW = img.naturalWidth || img.width;
    const srcH = img.naturalHeight || img.height;

    const baseScale = Math.min(1, maxSide / Math.max(srcW, srcH));
    const drawW = Math.max(1, Math.round(srcW * baseScale));
    const drawH = Math.max(1, Math.round(srcH * baseScale));

    const swap = rot === 90 || rot === 270;
    const rotW = swap ? drawH : drawW;
    const rotH = swap ? drawW : drawH;

    const rotCanvas = document.createElement('canvas');
    rotCanvas.width = rotW;
    rotCanvas.height = rotH;
    const rCtx = rotCanvas.getContext('2d', { willReadFrequently: filter !== 'original' });
    rCtx.fillStyle = '#FFFFFF';
    rCtx.fillRect(0, 0, rotW, rotH);
    rCtx.save();
    rCtx.translate(rotW / 2, rotH / 2);
    rCtx.rotate((rot * Math.PI) / 180);
    rCtx.drawImage(img, -drawW / 2, -drawH / 2, drawW, drawH);
    rCtx.restore();

    if (isFullCrop(crop)) {
      applyFilterInPlace(rCtx, rotW, rotH, filter);
      return rotCanvas;
    }

    const l = Math.max(0, Math.min(0.95, crop.left));
    const t = Math.max(0, Math.min(0.95, crop.top));
    const r = Math.max(l + 0.05, Math.min(1, crop.right));
    const b = Math.max(t + 0.05, Math.min(1, crop.bottom));

    const sx = Math.round(l * rotW);
    const sy = Math.round(t * rotH);
    const sw = Math.max(1, Math.min(rotW - sx, Math.round((r - l) * rotW)));
    const sh = Math.max(1, Math.min(rotH - sy, Math.round((b - t) * rotH)));

    const outCanvas = document.createElement('canvas');
    outCanvas.width = sw;
    outCanvas.height = sh;
    const oCtx = outCanvas.getContext('2d', { willReadFrequently: filter !== 'original' });
    oCtx.drawImage(rotCanvas, sx, sy, sw, sh, 0, 0, sw, sh);

    rotCanvas.width = 1;
    rotCanvas.height = 1;

    applyFilterInPlace(oCtx, sw, sh, filter);
    return outCanvas;
  }

  function canvasToJpegBytes(canvas, quality) {
    return new Promise((resolve, reject) => {
      canvas.toBlob(
        async (blob) => {
          if (!blob) {
            reject(new Error('Không thể nén ảnh JPEG.'));
            return;
          }
          const buf = await blob.arrayBuffer();
          resolve(new Uint8Array(buf));
        },
        'image/jpeg',
        quality
      );
    });
  }

  function renderA4SheetThumbnailBlob(pageCanvas, marginPt, autoLandscape, targetWidthPx) {
    const useLandscape = Boolean(autoLandscape && pageCanvas.width > pageCanvas.height);
    const pageW = useLandscape ? A4_HEIGHT_PT : A4_WIDTH_PT;
    const pageH = useLandscape ? A4_WIDTH_PT : A4_HEIGHT_PT;

    const outW = targetWidthPx || 280;
    const ptToPx = outW / pageW;
    const outH = Math.max(1, Math.round(pageH * ptToPx));

    const sheet = document.createElement('canvas');
    sheet.width = outW;
    sheet.height = outH;
    const ctx = sheet.getContext('2d');
    ctx.fillStyle = '#FFFFFF';
    ctx.fillRect(0, 0, outW, outH);

    const contentW = Math.max(1, pageW - marginPt * 2);
    const contentH = Math.max(1, pageH - marginPt * 2);
    const scale = Math.min(contentW / pageCanvas.width, contentH / pageCanvas.height);
    const drawnW = pageCanvas.width * scale * ptToPx;
    const drawnH = pageCanvas.height * scale * ptToPx;
    const dx = (outW - drawnW) / 2;
    const dy = (outH - drawnH) / 2;

    ctx.drawImage(pageCanvas, dx, dy, drawnW, drawnH);

    return new Promise((resolve) => {
      sheet.toBlob(
        (blob) => {
          sheet.width = 1;
          sheet.height = 1;
          resolve(blob);
        },
        'image/jpeg',
        0.78
      );
    });
  }

  /**
   * Pure binary PDF 1.4 writer embedding baseline JPEG streams via /DCTDecode on ISO A4 pages.
   */
  function assembleA4PdfBlob(encodedPages, options) {
    const marginPt = typeof options.marginPt === 'number' ? options.marginPt : 20;
    const autoLandscape = Boolean(options.autoLandscape);
    const encoder = new TextEncoder();

    const chunks = [];
    let byteOffset = 0;

    function pushStr(str) {
      const bytes = encoder.encode(str);
      chunks.push(bytes);
      byteOffset += bytes.length;
    }

    function pushBytes(u8) {
      chunks.push(u8);
      byteOffset += u8.length;
    }

    const pageCount = encodedPages.length;
    const totalObjects = 2 + pageCount * 3;
    const offsets = new Array(totalObjects + 1).fill(0);

    // PDF 1.4 header + binary marker
    pushStr('%PDF-1.4\n');
    pushBytes(new Uint8Array([0x25, 0xE2, 0xE3, 0xCF, 0xD3, 0x0A]));

    // 1 0 obj: Catalog
    offsets[1] = byteOffset;
    pushStr('1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n');

    // 2 0 obj: Pages
    const kidsRefs = [];
    for (let i = 0; i < pageCount; i++) {
      kidsRefs.push(`${5 + i * 3} 0 R`);
    }
    offsets[2] = byteOffset;
    pushStr(`2 0 obj\n<< /Type /Pages /Kids [ ${kidsRefs.join(' ')} ] /Count ${pageCount} >>\nendobj\n`);

    for (let i = 0; i < pageCount; i++) {
      const p = encodedPages[i];
      const imgObj = 3 + i * 3;
      const contentObj = 4 + i * 3;
      const pageObj = 5 + i * 3;

      const useLandscape = autoLandscape && p.width > p.height;
      const pageW = useLandscape ? A4_HEIGHT_PT : A4_WIDTH_PT;
      const pageH = useLandscape ? A4_WIDTH_PT : A4_HEIGHT_PT;

      const contentW = Math.max(1, pageW - marginPt * 2);
      const contentH = Math.max(1, pageH - marginPt * 2);
      const scale = Math.min(contentW / p.width, contentH / p.height);
      const drawnW = p.width * scale;
      const drawnH = p.height * scale;
      const xPt = (pageW - drawnW) / 2;
      const yPt = (pageH - drawnH) / 2;

      offsets[imgObj] = byteOffset;
      pushStr(
        `${imgObj} 0 obj\n` +
        `<< /Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} ` +
        `/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpegBytes.length} >>\n` +
        `stream\n`
      );
      pushBytes(p.jpegBytes);
      pushStr('\nendstream\nendobj\n');

      const streamCommands =
        `q\n` +
        `1 1 1 rg\n` +
        `0 0 ${pageW.toFixed(2)} ${pageH.toFixed(2)} re f\n` +
        `${drawnW.toFixed(3)} 0 0 ${drawnH.toFixed(3)} ${xPt.toFixed(3)} ${yPt.toFixed(3)} cm\n` +
        `/Im0 Do\n` +
        `Q\n`;
      const streamBytes = encoder.encode(streamCommands);

      offsets[contentObj] = byteOffset;
      pushStr(`${contentObj} 0 obj\n<< /Length ${streamBytes.length} >>\nstream\n`);
      pushBytes(streamBytes);
      pushStr('\nendstream\nendobj\n');

      offsets[pageObj] = byteOffset;
      pushStr(
        `${pageObj} 0 obj\n` +
        `<< /Type /Page /Parent 2 0 R /MediaBox [ 0 0 ${pageW.toFixed(2)} ${pageH.toFixed(2)} ] ` +
        `/Resources << /XObject << /Im0 ${imgObj} 0 R >> >> /Contents ${contentObj} 0 R >>\n` +
        `endobj\n`
      );
    }

    const xrefOffset = byteOffset;
    pushStr(`xref\n0 ${totalObjects + 1}\n`);
    pushStr('0000000000 65535 f \r\n');
    for (let id = 1; id <= totalObjects; id++) {
      const padded = String(offsets[id]).padStart(10, '0');
      pushStr(`${padded} 00000 n \r\n`);
    }

    pushStr(
      `trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R >>\n` +
      `startxref\n${xrefOffset}\n%%EOF\n`
    );

    return new Blob(chunks, { type: 'application/pdf' });
  }

  function arrayBufferToLatin1(bytes) {
    const chunkSize = 0x8000;
    const parts = [];
    for (let i = 0; i < bytes.length; i += chunkSize) {
      parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + chunkSize)));
    }
    return parts.join('');
  }

  /**
   * Extracts embedded JPEG (/DCTDecode) image streams directly from a PDF ArrayBuffer
   * so we do NOT need to store duplicate previewBuffers in IndexedDB!
   */
  function extractJpegBlobsFromPdfBuffer(arrayBuffer) {
    const bytes = new Uint8Array(arrayBuffer);
    const text = arrayBufferToLatin1(bytes);
    const blobs = [];

    const dictRegex = /<<([\s\S]*?)>>\s*stream\r?\n/g;
    let match;
    while ((match = dictRegex.exec(text)) !== null) {
      const dict = match[1];
      if (!/\/Subtype\s*\/Image\b/.test(dict)) continue;
      if (!/\/Filter\s*(?:\[\s*)?\/DCTDecode\b/.test(dict)) continue;

      const lenMatch = dict.match(/\/Length\s+(\d+)\b/);
      if (!lenMatch) continue;
      const length = parseInt(lenMatch[1], 10);
      if (!Number.isFinite(length) || length <= 4) continue;

      const startIdx = match.index + match[0].length;
      const endIdx = startIdx + length;
      if (endIdx > bytes.length) continue;

      // Verify JPEG SOI marker (0xFF 0xD8)
      if (bytes[startIdx] === 0xFF && bytes[startIdx + 1] === 0xD8) {
        const slice = bytes.slice(startIdx, endIdx);
        blobs.push(new Blob([slice], { type: 'image/jpeg' }));
      }
    }
    return blobs;
  }

  /**
   * Estimates page count from a PDF ArrayBuffer by counting /Type /Page dictionaries (excluding /Pages).
   */
  function estimatePdfPageCount(arrayBuffer) {
    const bytes = new Uint8Array(arrayBuffer);
    const text = arrayBufferToLatin1(bytes);
    const matches = text.match(/\/Type\s*\/Page\b(?!s)/g);
    return matches ? matches.length : 1;
  }

  /**
   * High-level pipeline: takes array of page items `{ blob, rotationDegrees, cropRect, filter }`
   * and returns `{ pdfBlob, thumbnailBlob }` (no redundant pagePreviewBlobs saved to IndexedDB).
   */
  async function generateA4PdfPackage(pages, options, onProgress) {
    if (!pages || !pages.length) {
      throw new Error('Chưa có trang nào để đóng gói PDF.');
    }
    const marginPt = typeof options.marginPt === 'number' ? options.marginPt : 20;
    const autoLandscape = Boolean(options.autoLandscape);
    const preset = QUALITY_PRESETS[options.quality] || QUALITY_PRESETS.standard;

    const encodedPages = [];
    let thumbnailBlob = null;

    for (let i = 0; i < pages.length; i++) {
      if (onProgress) onProgress(i + 1, pages.length);
      const p = pages[i];
      const img = await loadImageFromBlobOrUrl(p.blob);
      const canvas = renderProcessedCanvas(img, {
        rotationDegrees: p.rotationDegrees,
        cropRect: p.cropRect,
        filter: p.filter,
        maxSide: preset.maxSide
      });

      const jpegBytes = await canvasToJpegBytes(canvas, preset.jpegQuality);
      encodedPages.push({
        jpegBytes,
        width: canvas.width,
        height: canvas.height
      });

      if (i === 0) {
        thumbnailBlob = await renderA4SheetThumbnailBlob(canvas, marginPt, autoLandscape, 280);
      }

      canvas.width = 1;
      canvas.height = 1;
      await new Promise((r) => setTimeout(r, 10));
    }

    const pdfBlob = assembleA4PdfBlob(encodedPages, { marginPt, autoLandscape });
    return { pdfBlob, thumbnailBlob };
  }

  global.DocSnapEngine = {
    A4_WIDTH_PT,
    A4_HEIGHT_PT,
    QUALITY_PRESETS,
    isFullCrop,
    rotateCropRect90CW,
    loadImageFromBlobOrUrl,
    detectDocumentBounds,
    renderProcessedCanvas,
    generateA4PdfPackage,
    assembleA4PdfBlob,
    extractJpegBlobsFromPdfBuffer,
    estimatePdfPageCount
  };
})(window);
