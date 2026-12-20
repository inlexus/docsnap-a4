/**
 * DocSnap A4 v1.2.1 - Pure-JS Zero-Dependency Image Processor & ISO A4 PDF 1.4 Writer
 * Works 100% offline on iOS Safari, Android Chrome, and Desktop browsers.
 */
(function (global) {
  'use strict';

  // Exact ISO 216 A4 in PostScript points (72 pt/inch): 210mm x 297mm
  const A4_WIDTH_PT = 595.28;
  const A4_HEIGHT_PT = 841.89;

  const QUALITY_PRESETS = {
    light: { label: 'Nhẹ (150 DPI)', maxSide: 1754, jpegQuality: 0.68 },
    standard: { label: 'Tiêu chuẩn (240 DPI)', maxSide: 2806, jpegQuality: 0.82 },
    high: { label: 'Nét cao (300 DPI)', maxSide: 3508, jpegQuality: 0.86 }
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
      const shadowSatMax = Math.min(satThresh, paperSat + 12);
      const shadowLumMin = Math.floor(bgLumMedian * 0.72);
      const checkColoredDeskShadow = bgSatMedian > 22;
      for (let i = 0; i < total; i++) {
        const neutralEnough = sat[i] <= satThresh;
        const brightEnough = lum[i] >= lumThresh;
        const isDarkInk = lum[i] < lumThresh && sat[i] <= paperSat + 14 && lum[i] < bgLumMedian - 15;
        const isShadowedPaper = checkColoredDeskShadow && sat[i] <= shadowSatMax && lum[i] >= shadowLumMin;
        isPaper[i] = (neutralEnough && brightEnough) || isDarkInk || isShadowedPaper ? 1 : 0;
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

    // Slight inward trim to exclude wooden desk slivers around the sheet edge
    const inset = 0.004;
    const normLeft = Math.max(0, Math.min(0.9, leftIdx / w + inset));
    const normTop = Math.max(0, Math.min(0.9, topIdx / h + inset));
    const normRight = Math.max(normLeft + 0.1, Math.min(1, (rightIdx + 1) / w - inset));
    const normBottom = Math.max(normTop + 0.1, Math.min(1, (bottomIdx + 1) / h - inset));

    const area = (normRight - normLeft) * (normBottom - normTop);
    if (area < 0.2 || area > 0.95) return full;

    canvas.width = 1;
    canvas.height = 1;
    return { left: normLeft, top: normTop, right: normRight, bottom: normBottom };
  }

  /**
   * Zero-halo Local Illumination Normalization (Morphological Closing: Dilate -> Erode -> Blur)
   * + deeper black-point LUT + 3-row Unsharp Mask for razor-sharp text on pure white paper.
   */
  function applyFilterInPlace(ctx, w, h, filter) {
    if (!filter || filter === 'original') return;

    const longest = Math.max(1, w, h);
    const bgScale = 144 / longest;
    const bgW = Math.max(Math.min(16, w), Math.min(w, Math.round(w * bgScale)));
    const bgH = Math.max(Math.min(16, h), Math.min(h, Math.round(h * bgScale)));

    // 1. Downscale source canvas to estimate local paper illumination at 144px max side
    const smallCanvas = document.createElement('canvas');
    smallCanvas.width = bgW;
    smallCanvas.height = bgH;
    const sCtx = smallCanvas.getContext('2d', { willReadFrequently: true });
    sCtx.imageSmoothingEnabled = true;
    sCtx.imageSmoothingQuality = 'high';
    sCtx.drawImage(ctx.canvas, 0, 0, bgW, bgH);

    const smallImg = sCtx.getImageData(0, 0, bgW, bgH);
    const sd = smallImg.data;
    const dilated = new Uint8ClampedArray(sd.length);
    const eroded = new Uint8ClampedArray(sd.length);

    // Pass 1: 3x3 per-channel maximum (dilation erases dark ink, lines, and stamps)
    for (let y = 0; y < bgH; y++) {
      const y0 = Math.max(0, y - 1);
      const y1 = Math.min(bgH - 1, y + 1);
      for (let x = 0; x < bgW; x++) {
        const x0 = Math.max(0, x - 1);
        const x1 = Math.min(bgW - 1, x + 1);
        let maxR = 0, maxG = 0, maxB = 0;
        for (let ny = y0; ny <= y1; ny++) {
          const rowOff = ny * bgW;
          for (let nx = x0; nx <= x1; nx++) {
            const off = (rowOff + nx) * 4;
            if (sd[off] > maxR) maxR = sd[off];
            if (sd[off + 1] > maxG) maxG = sd[off + 1];
            if (sd[off + 2] > maxB) maxB = sd[off + 2];
          }
        }
        const outOff = (y * bgW + x) * 4;
        dilated[outOff] = maxR;
        dilated[outOff + 1] = maxG;
        dilated[outOff + 2] = maxB;
        dilated[outOff + 3] = 255;
      }
    }

    // Pass 2: 3x3 per-channel minimum (erosion closes back to exact shadow boundary -> ZERO HALO!)
    for (let y = 0; y < bgH; y++) {
      const y0 = Math.max(0, y - 1);
      const y1 = Math.min(bgH - 1, y + 1);
      for (let x = 0; x < bgW; x++) {
        const x0 = Math.max(0, x - 1);
        const x1 = Math.min(bgW - 1, x + 1);
        let minR = 255, minG = 255, minB = 255;
        for (let ny = y0; ny <= y1; ny++) {
          const rowOff = ny * bgW;
          for (let nx = x0; nx <= x1; nx++) {
            const off = (rowOff + nx) * 4;
            if (dilated[off] < minR) minR = dilated[off];
            if (dilated[off + 1] < minG) minG = dilated[off + 1];
            if (dilated[off + 2] < minB) minB = dilated[off + 2];
          }
        }
        const outOff = (y * bgW + x) * 4;
        eroded[outOff] = minR;
        eroded[outOff + 1] = minG;
        eroded[outOff + 2] = minB;
        eroded[outOff + 3] = 255;
      }
    }

    // Pass 3: 3x3 box blur for smooth lighting transitions
    for (let y = 0; y < bgH; y++) {
      const y0 = Math.max(0, y - 1);
      const y1 = Math.min(bgH - 1, y + 1);
      for (let x = 0; x < bgW; x++) {
        const x0 = Math.max(0, x - 1);
        const x1 = Math.min(bgW - 1, x + 1);
        let sumR = 0, sumG = 0, sumB = 0, cnt = 0;
        for (let ny = y0; ny <= y1; ny++) {
          const rowOff = ny * bgW;
          for (let nx = x0; nx <= x1; nx++) {
            const off = (rowOff + nx) * 4;
            sumR += eroded[off];
            sumG += eroded[off + 1];
            sumB += eroded[off + 2];
            cnt++;
          }
        }
        const outOff = (y * bgW + x) * 4;
        sd[outOff] = (sumR / cnt) | 0;
        sd[outOff + 1] = (sumG / cnt) | 0;
        sd[outOff + 2] = (sumB / cnt) | 0;
        sd[outOff + 3] = 255;
      }
    }
    sCtx.putImageData(smallImg, 0, 0);

    // 2. Bilinear upscale background map to full dimensions
    const bgCanvas = document.createElement('canvas');
    bgCanvas.width = w;
    bgCanvas.height = h;
    const bCtx = bgCanvas.getContext('2d', { willReadFrequently: true });
    bCtx.imageSmoothingEnabled = true;
    bCtx.imageSmoothingQuality = 'high';
    bCtx.drawImage(smallCanvas, 0, 0, w, h);

    smallCanvas.width = 1;
    smallCanvas.height = 1;

    // 3. Precompute deeper black-point tone-curve LUT matching Android ScanPDF A4 v1.6.1
    const lut = new Uint8Array(256);
    if (filter === 'enhanced') {
      for (let v = 0; v < 256; v++) {
        if (v >= 224) lut[v] = 255;
        else if (v <= 52) lut[v] = 0;
        else {
          const t = (v - 52) / 172;
          lut[v] = Math.max(0, Math.min(255, Math.round(Math.pow(t, 1.22) * 255)));
        }
      }
    } else if (filter === 'bw') {
      for (let v = 0; v < 256; v++) {
        if (v >= 210) lut[v] = 255;
        else if (v <= 72) lut[v] = 0;
        else {
          const t = (v - 72) / 138;
          lut[v] = Math.max(0, Math.min(255, Math.round(Math.pow(t, 1.30) * 255)));
        }
      }
    }

    // 4. Divide source pixels by local illumination background
    const imgData = ctx.getImageData(0, 0, w, h);
    const bgData = bCtx.getImageData(0, 0, w, h).data;
    const d = imgData.data;

    bgCanvas.width = 1;
    bgCanvas.height = 1;

    if (filter === 'enhanced') {
      for (let i = 0; i < d.length; i += 4) {
        const br = bgData[i] < 44 ? 44 : bgData[i];
        const bg = bgData[i + 1] < 44 ? 44 : bgData[i + 1];
        const bb = bgData[i + 2] < 44 ? 44 : bgData[i + 2];
        const nr = Math.min(255, ((d[i] * 255) / br) | 0);
        const ng = Math.min(255, ((d[i + 1] * 255) / bg) | 0);
        const nb = Math.min(255, ((d[i + 2] * 255) / bb) | 0);
        d[i] = lut[nr];
        d[i + 1] = lut[ng];
        d[i + 2] = lut[nb];
      }
    } else if (filter === 'bw') {
      for (let i = 0; i < d.length; i += 4) {
        const br = bgData[i] < 44 ? 44 : bgData[i];
        const bg = bgData[i + 1] < 44 ? 44 : bgData[i + 1];
        const bb = bgData[i + 2] < 44 ? 44 : bgData[i + 2];
        const nr = Math.min(255, ((d[i] * 255) / br) | 0);
        const ng = Math.min(255, ((d[i + 1] * 255) / bg) | 0);
        const nb = Math.min(255, ((d[i + 2] * 255) / bb) | 0);
        const gray = ((nr * 299 + ng * 587 + nb * 114) / 1000) | 0;
        const out = lut[gray];
        d[i] = out;
        d[i + 1] = out;
        d[i + 2] = out;
      }
    }

    // 5. Fast 3-row sliding Unsharp Mask (no extra full-image allocation!)
    if (w >= 3 && h >= 3) {
      const rowStride = w * 4;
      let prevRow = new Uint8ClampedArray(d.subarray(0, rowStride));
      let currRow = new Uint8ClampedArray(d.subarray(rowStride, rowStride * 2));
      for (let y = 1; y < h - 1; y++) {
        const nextStart = (y + 1) * rowStride;
        const nextRow = d.subarray(nextStart, nextStart + rowStride);
        const dstStart = y * rowStride;
        for (let x = 1; x < w - 1; x++) {
          const i = x * 4;
          let sumR = 0, sumG = 0, sumB = 0;
          for (let dx = -4; dx <= 4; dx += 4) {
            sumR += prevRow[i + dx] + currRow[i + dx] + nextRow[i + dx];
            sumG += prevRow[i + dx + 1] + currRow[i + dx + 1] + nextRow[i + dx + 1];
            sumB += prevRow[i + dx + 2] + currRow[i + dx + 2] + nextRow[i + dx + 2];
          }
          const r = currRow[i];
          const g = currRow[i + 1];
          const b = currRow[i + 2];
          const dr = r - ((sumR / 9) | 0);
          const dg = g - ((sumG / 9) | 0);
          const db = b - ((sumB / 9) | 0);
          if (Math.abs(dr) >= 4) d[dstStart + i] = Math.max(0, Math.min(255, r + ((dr * 55) / 100 | 0)));
          if (Math.abs(dg) >= 4) d[dstStart + i + 1] = Math.max(0, Math.min(255, g + ((dg * 55) / 100 | 0)));
          if (Math.abs(db) >= 4) d[dstStart + i + 2] = Math.max(0, Math.min(255, b + ((db * 55) / 100 | 0)));
        }
        const savedNext = new Uint8ClampedArray(nextRow);
        prevRow = currRow;
        currRow = savedNext;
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
