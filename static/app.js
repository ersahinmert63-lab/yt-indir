(() => {
  'use strict';

  const state = {
    mode: 'single',
    panel: 'queue',
    formats: [],
    qualities: [],
    preview: null,
    openLogs: new Set(),
    lastInfoUrl: '',
    infoTimer: null,
    adbConnected: false,
    sentIds: new Set(safeJsonParse(localStorage.getItem('sentIds'), [])),
    lastJobsSig: '',
    lastFilesSig: '',
    lastHistorySig: '',
    seenJobIds: new Set(),
    statusTimer: null,
  };

  function safeJsonParse(raw, fallback) {
    try {
      const val = JSON.parse(raw || 'null');
      return val === null ? fallback : val;
    } catch {
      return fallback;
    }
  }

  function escapeHtml(value) {
    return String(value ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function safeUrl(value) {
    const s = String(value || '').trim();
    if (!s) return '';
    if (s.startsWith('https://') || s.startsWith('http://')) return escapeHtml(s);
    return '';
  }

  function formatBytes(bytes) {
    const n = Number(bytes) || 0;
    if (n <= 0) return '0 B';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    const idx = Math.min(Math.floor(Math.log(n) / Math.log(1024)), units.length - 1);
    const val = n / Math.pow(1024, idx);
    return `${val >= 100 || idx === 0 ? val.toFixed(0) : val.toFixed(1)} ${units[idx]}`;
  }

  function parseClipSeconds(raw) {
    const s = String(raw || '').trim();
    if (!s) return null;
    if (!/^\d{1,3}(?::[0-5]?\d){0,2}$/.test(s)) return null;
    const parts = s.split(':').map(Number);
    if (parts.some((n) => !Number.isFinite(n))) return null;
    if (parts.length === 1) return parts[0];
    if (parts.length === 2) return parts[0] * 60 + parts[1];
    return parts[0] * 3600 + parts[1] * 60 + parts[2];
  }

  function getClipRatio(duration) {
    const dur = Number(duration) || 0;
    if (state.mode !== 'single' || dur <= 0) return { ratio: 1, clipped: false };
    const startRaw = (el('clipStart')?.value || '').trim();
    const endRaw = (el('clipEnd')?.value || '').trim();
    if (!startRaw && !endRaw) return { ratio: 1, clipped: false };
    const startSec = startRaw ? parseClipSeconds(startRaw) : 0;
    const endSec = endRaw ? parseClipSeconds(endRaw) : dur;
    if (startSec === null || endSec === null) return { ratio: 1, clipped: false };
    const clampedStart = Math.max(0, Math.min(dur, startSec));
    const clampedEnd = Math.max(0, Math.min(dur, endSec));
    if (clampedEnd <= clampedStart) return { ratio: 1, clipped: false };
    const span = clampedEnd - clampedStart;
    return { ratio: span / dur, clipped: span < dur - 0.5 };
  }

  function getFormatObj(fmtId) {
    return state.formats.find((f) => f.id === fmtId) || null;
  }

  function setBadgeText(text, variant = '') {
    const badge = el('sizeEstimateBadge');
    if (!badge) return;
    const changed = badge.textContent !== text;
    badge.textContent = text;
    badge.classList.toggle('muted', variant === 'muted');
    badge.classList.toggle('playlist', variant === 'playlist');
    if (changed) {
      badge.classList.remove('pop');
      void badge.offsetWidth;
      badge.classList.add('pop');
    }
  }

  function updateCompatBadge(fmtObj, fmtId) {
    const badge = el('formatCompatBadge');
    if (!badge) return;
    const isNative = fmtObj
      ? Boolean(fmtObj.mac_native)
      : ['mp4', 'mp3', 'm4a', 'wav'].includes(fmtId);
    const compatTip = fmtObj?.compat || (isNative ? 'Mac QuickTime uyumlu' : 'VLC / IINA gerekir');
    badge.className = isNative ? 'badge badge--emerald' : 'badge badge--amber';
    badge.textContent = isNative ? '✓ Mac Uyumlu' : '⚠ VLC / IINA gerekir';
    badge.title = compatTip;
  }

  function updateCompareToggleVisibility() {
    const toggle = el('formatTableToggle');
    const wrap = el('formatTableWrap');
    if (!toggle || !wrap) return;
    const pv = state.mode === 'single' ? state.preview : null;
    const hasRows = Boolean(
      pv &&
      !pv.is_playlist &&
      ((Array.isArray(pv.available_profiles) && pv.available_profiles.length) ||
        (pv.audio_estimates && Object.keys(pv.audio_estimates).length))
    );
    toggle.classList.toggle('hidden', !hasRows);
    if (!hasRows) {
      toggle.setAttribute('aria-expanded', 'false');
      wrap.classList.remove('open');
    }
  }

  function updateFormatEstimate() {
    const fmtId = el('formatSelect')?.value || 'mp4';
    const qId = el('qualitySelect')?.value || 'best';
    const fmtObj = getFormatObj(fmtId);
    const detailEl = el('formatDetailText');
    const audio = isAudioFormat(fmtId);
    const desc = fmtObj?.desc || (audio ? 'Ses indirme formatı' : 'Video indirme formatı');

    updateCompatBadge(fmtObj, fmtId);
    updateCompareToggleVisibility();

    const pv = state.mode === 'single' ? state.preview : null;
    let detailHtml = escapeHtml(desc);

    if (!pv) {
      if (detailEl) detailEl.innerHTML = detailHtml;
      setBadgeText(state.mode === 'bulk' ? 'Toplu mod' : 'Önizle ile boyut gör', 'muted');
      highlightSelectedFormatRow();
      return;
    }

    if (pv.is_playlist) {
      const cnt = Number(pv.playlist_count) || 0;
      if (pv.playlist_duration_str) {
        detailHtml += ` <span class="format-detail-sub">· Toplam süre ${escapeHtml(pv.playlist_duration_str)}</span>`;
      }
      if (detailEl) detailEl.innerHTML = detailHtml;
      setBadgeText(`~${cnt} video (çalma listesi)`, 'playlist');
      highlightSelectedFormatRow();
      return;
    }

    const { ratio, clipped } = getClipRatio(pv.duration);
    const clipSuffix = clipped ? ' (Klip)' : '';

    if (audio) {
      const est = pv.audio_estimates?.[fmtId];
      if (est && est.bytes > 0) {
        const subBits = [];
        if (est.codec) subBits.push(est.codec);
        if (est.abr) subBits.push(`~${est.abr} kbps`);
        if (subBits.length) {
          detailHtml += ` <span class="format-detail-sub">· ${escapeHtml(subBits.join(' · '))}</span>`;
        }
        const scaled = Math.max(1024, Math.round(est.bytes * ratio));
        const prefix = est.exact && !clipped ? '' : '≈ ';
        setBadgeText(`${prefix}${formatBytes(scaled)}${clipSuffix}`, '');
      } else {
        setBadgeText('Boyut hesaplanamadı', 'muted');
      }
    } else {
      const est = pv.video_estimates?.[qId] || pv.video_estimates?.best;
      if (est && est.bytes > 0) {
        const subBits = [];
        if (est.height) subBits.push(est.width ? `${est.width}×${est.height}` : `${est.height}p`);
        if (est.fps) subBits.push(`${est.fps} fps`);
        const codecs = [est.vcodec, est.acodec].filter(Boolean).join('+');
        if (codecs) subBits.push(codecs);
        if (subBits.length) {
          detailHtml += ` <span class="format-detail-sub">· ${escapeHtml(subBits.join(' · '))}</span>`;
        }
        const scaled = Math.max(1024, Math.round(est.bytes * ratio));
        const prefix = est.exact && !clipped ? '' : '≈ ';
        setBadgeText(`${prefix}${formatBytes(scaled)}${clipSuffix}`, '');
      } else {
        setBadgeText('Boyut hesaplanamadı', 'muted');
      }
    }

    if (detailEl) detailEl.innerHTML = detailHtml;
    highlightSelectedFormatRow();
  }

  function highlightSelectedFormatRow() {
    const tbody = el('formatTableBody');
    if (!tbody) return;
    const fmtId = el('formatSelect')?.value || 'mp4';
    const qId = el('qualitySelect')?.value || 'best';
    const audio = isAudioFormat(fmtId);
    const pv = state.preview;
    const rows = tbody.querySelectorAll('.format-row');
    let matchedAny = false;
    rows.forEach((row) => {
      const kind = row.dataset.kind;
      let isSelected = false;
      if (audio && kind === 'audio') {
        isSelected = row.dataset.fmt === fmtId;
      } else if (!audio && kind === 'video') {
        isSelected = row.dataset.quality === qId;
      }
      if (isSelected) matchedAny = true;
      row.classList.toggle('selected', isSelected);
      row.setAttribute('aria-selected', String(isSelected));
    });
    if (!audio && !matchedAny && pv?.available_profiles?.length) {
      const firstVideo = tbody.querySelector('.format-row[data-kind="video"]');
      if (firstVideo && qId === 'best') {
        firstVideo.classList.add('selected');
        firstVideo.setAttribute('aria-selected', 'true');
      }
    }
  }

  function renderFormatTable(info) {
    const tbody = el('formatTableBody');
    if (!tbody) return;
    if (!info || info.is_playlist) {
      tbody.innerHTML = '';
      updateCompareToggleVisibility();
      return;
    }

    const profiles = Array.isArray(info.available_profiles) ? info.available_profiles : [];
    const audioEst = info.audio_estimates || {};
    const audioOrder = ['mp3', 'm4a', 'opus', 'wav'];
    const hasAudio = audioOrder.some((id) => audioEst[id]);

    if (!profiles.length && !hasAudio) {
      tbody.innerHTML = '';
      updateCompareToggleVisibility();
      return;
    }

    const selectedFmtId = el('formatSelect')?.value || 'mp4';
    const selectedVideoFmtId = isAudioFormat(selectedFmtId) ? 'mp4' : selectedFmtId;
    const selectedVideoFmt = getFormatObj(selectedVideoFmtId);
    const videoNative = selectedVideoFmt ? Boolean(selectedVideoFmt.mac_native) : selectedVideoFmtId === 'mp4';
    const videoCompatHtml = videoNative
      ? '<span class="badge badge--emerald">✓ Mac Uyumlu</span>'
      : '<span class="badge badge--amber">⚠ VLC / IINA</span>';

    const { ratio, clipped } = getClipRatio(info.duration);
    const rows = [];

    if (profiles.length) {
      rows.push(`<tr class="format-row-group"><td colspan="4">Video Profilleri (${escapeHtml(selectedVideoFmtId.toUpperCase())})</td></tr>`);
      for (const p of profiles) {
        const resFps = [p.resolution || '', p.fps ? `${p.fps} fps` : ''].filter(Boolean).join(' · ');
        const codecs = [p.vcodec, p.acodec].filter(Boolean).join('+');
        const br = p.vbr ? `${p.vbr} kbps` : '';
        const detail = [resFps, codecs, br].filter(Boolean).join(' · ') || '–';
        const estText = p.bytes > 0
          ? `${p.exact && !clipped ? '' : '≈ '}${formatBytes(Math.max(1024, Math.round(p.bytes * ratio)))}${clipped ? ' (Klip)' : ''}`
          : '–';
        const valClass = p.exact && !clipped ? 'fmt-est-value' : 'fmt-est-value fmt-est-approx';
        rows.push(`<tr class="format-row" tabindex="0" role="button" data-kind="video" data-quality="${escapeHtml(p.quality)}" data-label="${escapeHtml(p.label)}">
          <td><strong>${escapeHtml(p.label)}</strong></td>
          <td>${escapeHtml(detail)}</td>
          <td>${videoCompatHtml}</td>
          <td class="col-size"><span class="${valClass}">${escapeHtml(estText)}</span></td>
        </tr>`);
      }
    }

    if (hasAudio) {
      rows.push('<tr class="format-row-group"><td colspan="4">Ses Formatları</td></tr>');
      for (const id of audioOrder) {
        const est = audioEst[id];
        if (!est) continue;
        const fmtObj = getFormatObj(id);
        const shortLabel = `${id.toUpperCase()} Ses`;
        const isNative = fmtObj ? Boolean(fmtObj.mac_native) : ['mp3', 'm4a', 'wav'].includes(id);
        const compatHtml = isNative
          ? '<span class="badge badge--emerald">✓ Mac Uyumlu</span>'
          : '<span class="badge badge--amber">⚠ VLC / IINA</span>';
        const detail = [est.codec || id.toUpperCase(), est.abr ? `~${est.abr} kbps` : ''].filter(Boolean).join(' · ');
        const estText = est.bytes > 0
          ? `${est.exact && !clipped ? '' : '≈ '}${formatBytes(Math.max(1024, Math.round(est.bytes * ratio)))}${clipped ? ' (Klip)' : ''}`
          : '–';
        const valClass = est.exact && !clipped ? 'fmt-est-value' : 'fmt-est-value fmt-est-approx';
        rows.push(`<tr class="format-row" tabindex="0" role="button" data-kind="audio" data-fmt="${escapeHtml(id)}" data-label="${escapeHtml(shortLabel)}">
          <td><strong>${escapeHtml(shortLabel)}</strong></td>
          <td>${escapeHtml(detail)}</td>
          <td>${compatHtml}</td>
          <td class="col-size"><span class="${valClass}">${escapeHtml(estText)}</span></td>
        </tr>`);
      }
    }

    tbody.innerHTML = rows.join('');
    updateCompareToggleVisibility();
    highlightSelectedFormatRow();
  }

  function applyFormatRowSelection(row) {
    const fmtSel = el('formatSelect');
    const qSel = el('qualitySelect');
    if (!fmtSel || !qSel) return;
    const kind = row.dataset.kind;
    const label = row.dataset.label || '';
    if (kind === 'audio') {
      const fmtId = row.dataset.fmt;
      if (fmtId && [...fmtSel.options].some((o) => o.value === fmtId)) {
        fmtSel.value = fmtId;
        localStorage.setItem('last_fmt', fmtId);
      }
    } else if (kind === 'video') {
      if (isAudioFormat(fmtSel.value)) {
        fmtSel.value = 'mp4';
        localStorage.setItem('last_fmt', 'mp4');
      }
      const qId = row.dataset.quality || 'best';
      if ([...qSel.options].some((o) => o.value === qId)) {
        qSel.value = qId;
        localStorage.setItem('last_quality', qId);
      }
    }
    syncQualityVisibility();
    updateFormatEstimate();
    if (label) showToast(`${label} seçildi`, 'info');
  }

  function formatDateTR(unixSec) {
    if (!unixSec) return '';
    try {
      return new Intl.DateTimeFormat('tr-TR', {
        day: '2-digit',
        month: 'short',
        hour: '2-digit',
        minute: '2-digit',
      }).format(new Date(unixSec * 1000));
    } catch {
      return '';
    }
  }

  function parseBatchUrls(text) {
    const seen = new Set();
    const out = [];
    for (const raw of String(text || '').split(/\r?\n/)) {
      const s = raw.trim();
      if ((s.startsWith('http://') || s.startsWith('https://')) && !seen.has(s)) {
        seen.add(s);
        out.push(s);
      }
    }
    return out;
  }

  function showToast(message, type = 'info') {
    const root = document.getElementById('toast');
    if (!root) return;
    const el = document.createElement('div');
    el.className = `toast toast--${type}`;
    el.textContent = message;
    root.appendChild(el);
    requestAnimationFrame(() => el.classList.add('show'));
    setTimeout(() => {
      el.classList.remove('show');
      setTimeout(() => el.remove(), 380);
    }, 3400);
  }

  async function api(path, options = {}) {
    const opts = { ...options };
    if (opts.body && typeof opts.body !== 'string') {
      opts.headers = { 'Content-Type': 'application/json', ...(opts.headers || {}) };
      opts.body = JSON.stringify(opts.body);
    }
    const res = await fetch(path, opts);
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(data.error || data.message || `Sunucu hatası (${res.status})`);
    }
    return data;
  }

  function el(id) {
    return document.getElementById(id);
  }

  function syncPrefsUI() {
    const cbSb = el('cbSponsorblock');
    const cbMeta = el('cbEmbedMeta');
    const cbAuto = el('cbAutosend');
    if (cbSb) cbSb.checked = localStorage.getItem('sponsorblock') !== '0';
    if (cbMeta) cbMeta.checked = localStorage.getItem('embed_meta') !== '0';
    if (cbAuto) cbAuto.checked = localStorage.getItem('autosend') === '1';

    cbSb?.addEventListener('change', () => {
      localStorage.setItem('sponsorblock', cbSb.checked ? '1' : '0');
    });
    cbMeta?.addEventListener('change', () => {
      localStorage.setItem('embed_meta', cbMeta.checked ? '1' : '0');
    });
    cbAuto?.addEventListener('change', () => {
      localStorage.setItem('autosend', cbAuto.checked ? '1' : '0');
      showToast(cbAuto.checked ? 'Otomatik telefon gönderimi açıldı' : 'Otomatik telefon gönderimi kapatıldı', 'info');
    });
  }

  function populateSelects(formats, qualities) {
    const fmtSel = el('formatSelect');
    const qSel = el('qualitySelect');

    if (Array.isArray(formats) && formats.length && !state.formats.length) {
      state.formats = formats;
      const savedFmt = localStorage.getItem('last_fmt') || 'mp4';
      fmtSel.innerHTML = formats
        .map((f) => `<option value="${escapeHtml(f.id)}">${escapeHtml(f.label)}</option>`)
        .join('');
      if (formats.some((f) => f.id === savedFmt)) fmtSel.value = savedFmt;
      fmtSel.addEventListener('change', () => {
        localStorage.setItem('last_fmt', fmtSel.value);
        syncQualityVisibility();
        if (state.preview && !state.preview.is_playlist) {
          renderFormatTable(state.preview);
        }
        updateFormatEstimate();
      });
    }

    if (Array.isArray(qualities) && qualities.length && !state.qualities.length) {
      state.qualities = qualities;
      const savedQ = localStorage.getItem('last_quality') || 'best';
      qSel.innerHTML = qualities
        .map((q) => `<option value="${escapeHtml(q.id)}">${escapeHtml(q.label)}</option>`)
        .join('');
      if (qualities.some((q) => q.id === savedQ)) qSel.value = savedQ;
      qSel.addEventListener('change', () => {
        localStorage.setItem('last_quality', qSel.value);
        updateFormatEstimate();
      });
    }

    syncQualityVisibility();
    updateFormatEstimate();
  }

  function isAudioFormat(fmtId) {
    const found = state.formats.find((f) => f.id === fmtId);
    return found ? Boolean(found.is_audio) : ['mp3', 'm4a', 'opus', 'wav'].includes(fmtId);
  }

  function syncQualityVisibility() {
    const fmtSel = el('formatSelect');
    const qSel = el('qualitySelect');
    const qField = qSel?.closest('.field');
    if (!fmtSel || !qSel || !qField) return;
    const audio = isAudioFormat(fmtSel.value);
    qSel.disabled = audio;
    qField.classList.toggle('disabled', audio);
  }

  function setMode(mode) {
    state.mode = mode === 'bulk' ? 'bulk' : 'single';
    const isBulk = state.mode === 'bulk';
    el('tabSingle')?.classList.toggle('active', !isBulk);
    el('tabBulk')?.classList.toggle('active', isBulk);
    el('panelSingle')?.classList.toggle('hidden', isBulk);
    el('panelBulk')?.classList.toggle('hidden', !isBulk);
    const slider = el('pillSlider');
    if (slider) {
      slider.style.width = '50%';
      slider.style.transform = isBulk ? 'translateX(100%)' : 'translateX(0%)';
    }
    el('clipRow')?.classList.toggle('dimmed', isBulk);
    const lbl = el('startBtnLabel');
    if (lbl) lbl.textContent = isBulk ? 'Tümünü Kuyruğa Ekle' : 'İndir';
    updateFormatEstimate();
  }

  function showPanel(panel) {
    const map = { queue: 0, files: 1, history: 2 };
    if (!(panel in map)) panel = 'queue';
    state.panel = panel;
    el('tabQueue')?.classList.toggle('active', panel === 'queue');
    el('tabFiles')?.classList.toggle('active', panel === 'files');
    el('tabHistory')?.classList.toggle('active', panel === 'history');
    el('panelQueue')?.classList.toggle('active', panel === 'queue');
    el('panelQueue')?.classList.toggle('hidden', panel !== 'queue');
    el('panelFiles')?.classList.toggle('active', panel === 'files');
    el('panelFiles')?.classList.toggle('hidden', panel !== 'files');
    el('panelHistory')?.classList.toggle('active', panel === 'history');
    el('panelHistory')?.classList.toggle('hidden', panel !== 'history');
    const slider = el('tabSlider');
    if (slider) {
      slider.style.width = '33.333%';
      slider.style.transform = `translateX(${map[panel] * 100}%)`;
    }
    if (panel === 'files') refreshFiles();
    if (panel === 'history') refreshHistory();
  }

  function toggleDrawer(which) {
    if (which === 'adv') {
      const btn = el('advToggle');
      const body = el('advBody');
      if (!btn || !body) return;
      const open = btn.getAttribute('aria-expanded') === 'true';
      btn.setAttribute('aria-expanded', String(!open));
      body.classList.toggle('open', !open);
    } else if (which === 'fmt') {
      const btn = el('formatTableToggle');
      const body = el('formatTableWrap');
      if (!btn || !body) return;
      const open = btn.getAttribute('aria-expanded') === 'true';
      btn.setAttribute('aria-expanded', String(!open));
      body.classList.toggle('open', !open);
    }
  }

  async function pasteFromClipboard() {
    try {
      const text = (await navigator.clipboard.readText()).trim();
      if (!text) {
        showToast('Panoda metin bulunamadı', 'info');
        return;
      }
      if (state.mode === 'bulk') {
        const ta = el('bulkTextarea');
        ta.value = ta.value ? `${ta.value.trim()}\n${text}` : text;
        updateBulkCount();
      } else {
        el('urlInput').value = text;
        if (text.startsWith('http://') || text.startsWith('https://')) {
          previewUrl();
        }
      }
      showToast('Bağlantı yapıştırıldı', 'success');
    } catch {
      showToast('Pano izni verilemedi, elle yapıştırın', 'error');
    }
  }

  function updateBulkCount() {
    const count = parseBatchUrls(el('bulkTextarea')?.value || '').length;
    const node = el('bulkCount');
    if (node) node.textContent = `Geçerli URL: ${count}`;
  }

  function renderPreview(info) {
    const card = el('previewCard');
    const thumb = el('previewThumb');
    const title = el('previewTitle');
    const meta = el('previewMeta');
    const resWrap = el('previewRes');
    if (!card) return;

    if (!info) {
      card.style.display = 'none';
      card.classList.remove('show');
      renderFormatTable(null);
      updateFormatEstimate();
      return;
    }

    if (info.thumbnail) {
      thumb.src = info.thumbnail;
      thumb.classList.remove('hidden');
    } else {
      thumb.removeAttribute('src');
      thumb.classList.add('hidden');
    }

    title.textContent = info.title || info.url;
    const bits = [];
    if (info.platform) bits.push(`<span class="badge badge--purple">${escapeHtml(info.platform)}</span>`);
    if (info.uploader) bits.push(`<span>${escapeHtml(info.uploader)}</span>`);
    if (info.duration_str) bits.push(`<span class="badge badge--cyan">${escapeHtml(info.duration_str)}</span>`);
    if (info.is_playlist) {
      bits.push(`<span class="badge badge--emerald">Çalma listesi · ${Number(info.playlist_count) || 0} video</span>`);
      if (info.playlist_duration_str) {
        bits.push(`<span class="badge badge--cyan">Toplam ${escapeHtml(info.playlist_duration_str)}</span>`);
      }
    }
    meta.innerHTML = bits.join('');

    const resList = Array.isArray(info.resolutions) ? info.resolutions : [];
    resWrap.innerHTML = resList
      .map((r) => `<span class="badge">${r === '2160' ? '4K' : escapeHtml(r) + 'p'}</span>`)
      .join('');

    card.style.display = 'flex';
    card.classList.add('show');
    renderFormatTable(info);
    updateFormatEstimate();
  }

  async function previewUrl() {
    const url = (el('urlInput')?.value || '').trim();
    if (!url.startsWith('http://') && !url.startsWith('https://')) {
      showToast('Lütfen geçerli bir http/https bağlantısı girin', 'error');
      return;
    }
    const btn = el('previewBtn');
    if (btn) {
      btn.disabled = true;
      btn.textContent = 'Alınıyor…';
    }
    try {
      const info = await api('/api/info', { method: 'POST', body: { url } });
      if (!info.ok) {
        renderPreview(null);
        state.preview = null;
        showToast(info.error || 'Video bilgisi alınamadı', 'error');
        return;
      }
      state.preview = info;
      state.lastInfoUrl = url;
      renderPreview(info);
      if (info.is_playlist) {
        el('cbPlaylist').checked = true;
      }
    } catch (err) {
      showToast(err.message, 'error');
    } finally {
      if (btn) {
        btn.disabled = false;
        btn.innerHTML = `<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg> Önizle`;
      }
    }
  }

  function schedulePreview() {
    clearTimeout(state.infoTimer);
    const url = (el('urlInput')?.value || '').trim();
    if (!url) {
      state.preview = null;
      state.lastInfoUrl = '';
      renderPreview(null);
      return;
    }
    if ((!url.startsWith('http://') && !url.startsWith('https://')) || url === state.lastInfoUrl) return;
    state.infoTimer = setTimeout(() => {
      if ((el('urlInput')?.value || '').trim() === url) previewUrl();
    }, 650);
  }

  function currentOptions() {
    return {
      fmt: el('formatSelect')?.value || 'mp4',
      quality: el('qualitySelect')?.value || 'best',
      playlist: Boolean(el('cbPlaylist')?.checked),
      sponsorblock: Boolean(el('cbSponsorblock')?.checked),
      subs: el('subsSelect')?.value || 'off',
      embed_meta: Boolean(el('cbEmbedMeta')?.checked),
      clip_start: (el('clipStart')?.value || '').trim(),
      clip_end: (el('clipEnd')?.value || '').trim(),
    };
  }

  async function startDownload() {
    const opts = currentOptions();
    const btn = el('startBtn');
    if (btn) btn.disabled = true;
    try {
      if (state.mode === 'bulk') {
        const urls = parseBatchUrls(el('bulkTextarea')?.value || '');
        if (!urls.length) {
          showToast('En az bir geçerli bağlantı girin', 'error');
          return;
        }
        const res = await api('/api/start_batch', {
          method: 'POST',
          body: {
            urls,
            fmt: opts.fmt,
            quality: opts.quality,
            playlist: opts.playlist,
            sponsorblock: opts.sponsorblock,
            subs: opts.subs,
            embed_meta: opts.embed_meta,
          },
        });
        el('bulkTextarea').value = '';
        updateBulkCount();
        showToast(`${res.count || urls.length} bağlantı kuyruğa eklendi`, 'success');
      } else {
        const url = (el('urlInput')?.value || '').trim();
        if (!url.startsWith('http://') && !url.startsWith('https://')) {
          showToast('Geçerli bir video veya liste bağlantısı girin', 'error');
          return;
        }
        const pv = state.preview && state.preview.url === url ? state.preview : null;
        await api('/api/start', {
          method: 'POST',
          body: {
            url,
            ...opts,
            title: pv?.title || '',
            thumbnail: pv?.thumbnail || '',
            duration_str: pv?.duration_str || '',
            uploader: pv?.uploader || '',
          },
        });
        el('urlInput').value = '';
        state.preview = null;
        state.lastInfoUrl = '';
        renderPreview(null);
        showToast('İndirme başlatıldı', 'success');
      }
      showPanel('queue');
      await refreshStatus();
    } catch (err) {
      showToast(err.message, 'error');
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  async function openFolder() {
    try {
      await api('/api/open_folder', { method: 'POST', body: {} });
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function revealPath(path) {
    try {
      await api('/api/reveal', { method: 'POST', body: { path } });
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function deleteFile(path, name) {
    if (!window.confirm(`"${name}" dosyası kalıcı olarak silinsin mi?`)) return;
    try {
      await api('/api/delete_file', { method: 'POST', body: { path } });
      showToast('Dosya silindi', 'success');
      refreshFiles();
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function sendPhone(payload, buttonEl) {
    const oldText = buttonEl ? buttonEl.textContent : '';
    if (buttonEl) {
      buttonEl.disabled = true;
      buttonEl.textContent = 'Gönderiliyor…';
    }
    try {
      const res = await api('/api/send_phone', { method: 'POST', body: payload });
      showToast(res.message || (res.ok ? 'Telefona gönderildi' : 'Gönderilemedi'), res.ok ? 'success' : 'error');
      if (buttonEl) {
        buttonEl.textContent = res.ok ? 'Gönderildi' : 'Hata';
        setTimeout(() => {
          buttonEl.textContent = oldText;
          buttonEl.disabled = false;
        }, 2200);
      }
    } catch (err) {
      showToast(err.message, 'error');
      if (buttonEl) {
        buttonEl.textContent = oldText;
        buttonEl.disabled = false;
      }
    }
  }

  async function cancelJob(id) {
    try {
      await api('/api/cancel', { method: 'POST', body: { id } });
      showToast('İndirme iptal ediliyor', 'info');
      refreshStatus();
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function clearDone() {
    try {
      const res = await api('/api/clear_done', { method: 'POST', body: {} });
      showToast(res.removed ? `${res.removed} kayıt temizlendi` : 'Temizlenecek kayıt yok', 'info');
      refreshStatus();
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function clearHistory() {
    if (!window.confirm('Tüm indirme geçmişi temizlensin mi?')) return;
    try {
      await api('/api/history_clear', { method: 'POST', body: {} });
      showToast('Geçmiş temizlendi', 'success');
      refreshHistory();
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  async function refreshAdb(manual = false) {
    try {
      const res = await api('/api/adb_status');
      state.adbConnected = Boolean(res.connected);
      const dot = el('adbDot');
      const txt = el('adbText');
      if (dot) dot.classList.toggle('connected', state.adbConnected);
      if (txt) {
        if (state.adbConnected && res.devices?.length) {
          txt.textContent = res.devices.length === 1
            ? `Telefon: ${res.devices[0].model}`
            : `${res.devices.length} cihaz bağlı`;
        } else {
          txt.textContent = 'Cihaz yok';
        }
      }
      if (manual) {
        showToast(state.adbConnected ? 'Android cihaz algılandı' : 'Bağlı Android cihaz bulunamadı', state.adbConnected ? 'success' : 'info');
      }
    } catch {
      if (manual) showToast('ADB durumu okunamadı', 'error');
    }
  }

  function stateBadge(jobState) {
    if (jobState === 'done') return '<span class="badge badge--emerald">Tamamlandı</span>';
    if (jobState === 'error') return '<span class="badge badge--coral">Hata</span>';
    if (jobState === 'cancelled') return '<span class="badge">İptal</span>';
    if (jobState === 'converting') return '<span class="badge badge--amber">Mac uyumlu dönüştürülüyor…</span>';
    if (jobState === 'starting') return '<span class="badge badge--cyan">Başlatılıyor</span>';
    return '<span class="badge badge--purple">İndiriliyor</span>';
  }

  function renderJobs(jobs) {
    const list = el('queueList');
    const badge = el('badgeQueue');
    const clearBtn = el('clearDoneBtn');
    if (badge) badge.textContent = String(jobs.length);
    if (clearBtn) {
      const hasDone = jobs.some((j) => j.state === 'done' || j.state === 'error' || j.state === 'cancelled');
      clearBtn.disabled = !hasDone;
    }
    if (!list) return;

    if (!jobs.length) {
      if (state.lastJobsSig !== 'EMPTY') {
        list.innerHTML = `<div class="empty"><svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="10"/><path d="M9 16h6"/><path d="M9 12h6"/></svg><p>Henüz aktif indirme yok.</p></div>`;
        state.lastJobsSig = 'EMPTY';
        state.seenJobIds.clear();
      }
      return;
    }

    const sig = jobs
      .map((j) => `${j.id}:${j.state}:${j.title ? 1 : 0}:${j.error ? 1 : 0}:${(j.log_tail && j.log_tail.length) ? 1 : 0}:${state.openLogs.has(j.id) ? 1 : 0}:${j.filepath || ''}`)
      .join('|');

    if (sig === state.lastJobsSig) {
      // Yalnızca aktif işlerin ilerleme çubuğunu ve log metnini yerinde güncelle (DOM silinmez!)
      for (const j of jobs) {
        if (j.state !== 'starting' && j.state !== 'downloading' && j.state !== 'converting') continue;
        const card = list.querySelector(`.job-card[data-job-id="${CSS.escape ? CSS.escape(String(j.id)) : String(j.id)}"]`);
        if (!card) continue;
        const pct = Math.max(0, Math.min(100, Number(j.percent) || 0));
        const fill = card.querySelector('.fill');
        if (fill) fill.style.width = `${pct.toFixed(1)}%`;
        const nums = card.querySelector('.job-numbers');
        if (nums) {
          const itemLabel = j.item_total > 0 && j.item > 0 ? `<span>Öğe ${j.item}/${j.item_total}</span>` : '';
          const newHtml = `<span>%${pct.toFixed(1)}</span>${itemLabel}${j.speed ? `<span>${escapeHtml(j.speed)}</span>` : ''}${j.eta ? `<span>Kalan ${escapeHtml(j.eta)}</span>` : ''}`;
          if (nums.innerHTML !== newHtml) nums.innerHTML = newHtml;
        }
        if (state.openLogs.has(j.id)) {
          const pre = card.querySelector('.log-body');
          const logs = Array.isArray(j.log_tail) ? j.log_tail.join('\n') : '';
          if (pre && pre.textContent !== logs) pre.textContent = logs;
        }
      }
      return;
    }

    state.lastJobsSig = sig;
    list.innerHTML = jobs.map((j) => {
      const isNew = !state.seenJobIds.has(j.id);
      const thumb = safeUrl(j.thumbnail);
      const isRunning = j.state === 'starting' || j.state === 'downloading' || j.state === 'converting';
      const isDone = j.state === 'done';
      const pct = Math.max(0, Math.min(100, Number(j.percent) || 0));
      const hasFile = Boolean(j.filepath || (j.paths && j.paths.length));
      const primaryPath = j.filepath || (j.paths && j.paths[0]) || '';
      const logOpen = state.openLogs.has(j.id);
      const logs = Array.isArray(j.log_tail) ? j.log_tail.join('\n') : '';
      const clipLabel = (j.clip_start || j.clip_end) ? `<span class="badge badge--cyan">✂ ${escapeHtml(j.clip_start || '0')}–${escapeHtml(j.clip_end || 'son')}</span>` : '';
      const subLabel = j.subs && j.subs !== 'off' ? `<span class="badge">Altyazı: ${escapeHtml(j.subs === 'tr_en' ? 'TR+EN' : 'TR')}</span>` : '';
      const itemLabel = j.item_total > 0 && j.item > 0 ? `<span>Öğe ${j.item}/${j.item_total}</span>` : '';
      const fillClass = isDone ? 'done' : (j.state === 'error' ? 'error' : (j.state === 'cancelled' ? 'cancelled' : ''));

      return `<article class="job-card state-${escapeHtml(j.state)}${isNew ? ' card-enter' : ''}" data-job-id="${escapeHtml(j.id)}">
        <div class="job-left">
          <div class="job-thumb">
            ${thumb ? `<img src="${thumb}" alt="">` : `<div class="job-thumb-fallback"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><polygon points="5 3 19 12 5 21 5 3"/></svg></div>`}
            ${j.platform && j.platform !== 'Diger' ? `<span class="plat-badge">${escapeHtml(j.platform)}</span>` : ''}
          </div>
        </div>
        <div class="job-main">
          <div class="job-title" title="${escapeHtml(j.title || j.url)}">${escapeHtml(j.title || j.url)}</div>
          <div class="job-url">${escapeHtml(j.uploader ? `${j.uploader} · ` : '')}${escapeHtml(j.duration_str ? `${j.duration_str} · ` : '')}${escapeHtml(j.url)}</div>
          <div class="job-meta">
            ${stateBadge(j.state)}
            <span class="badge badge--purple">${escapeHtml(String(j.fmt || '').toUpperCase())}${!isAudioFormat(j.fmt) && j.quality ? ` · ${escapeHtml(j.quality === 'best' ? 'En iyi' : j.quality === '2160' ? '4K' : j.quality + 'p')}` : ''}</span>
            ${clipLabel}
            ${subLabel}
            ${j.sponsorblock ? '<span class="badge">SponsorBlock</span>' : ''}
          </div>
          <div class="job-progress">
            <div class="progress-bar">
              <div class="fill ${fillClass}" style="width:${pct.toFixed(1)}%"></div>
              <div class="shimmer ${isRunning ? '' : 'off'}"></div>
            </div>
            <div class="job-numbers">
              <span>%${pct.toFixed(1)}</span>
              ${itemLabel}
              ${j.speed ? `<span>${escapeHtml(j.speed)}</span>` : ''}
              ${j.eta ? `<span>Kalan ${escapeHtml(j.eta)}</span>` : ''}
            </div>
          </div>
          ${j.error ? `<div class="err-text">${escapeHtml(j.error)}</div>` : ''}
          <div class="job-actions">
            ${isRunning ? `<button class="btn btn-sm btn-danger" data-action="cancel" data-id="${escapeHtml(j.id)}">İptal</button>` : ''}
            ${isDone && hasFile ? `<button class="btn btn-sm btn-cyan" data-action="reveal" data-path="${escapeHtml(primaryPath)}">Finder'da Göster</button>` : ''}
            ${isDone && hasFile ? `<button class="btn btn-sm btn-green" data-action="send-job" data-id="${escapeHtml(j.id)}">Telefona Gönder</button>` : ''}
            ${logs ? `<button class="btn btn-sm btn-outline" data-action="toggle-log" data-id="${escapeHtml(j.id)}">${logOpen ? 'Logu Gizle' : 'Logu Göster'}</button>` : ''}
          </div>
          ${logs ? `<div class="log-drawer"><div class="log-body-wrap ${logOpen ? 'open' : ''}"><div class="log-body-inner"><pre class="log-body">${escapeHtml(logs)}</pre></div></div></div>` : ''}
        </div>
      </article>`;
    }).join('');
    for (const j of jobs) state.seenJobIds.add(j.id);
  }

  function scheduleStatusPoll(hasActive) {
    if (state.statusTimer) clearTimeout(state.statusTimer);
    let delay = hasActive ? 1000 : 3000;
    if (document.hidden) delay = Math.max(delay, 5000);
    state.statusTimer = setTimeout(refreshStatus, delay);
  }

  async function refreshStatus() {
    let hasActive = false;
    try {
      const data = await api('/api/status');
      if (data.download_dir) {
        const nextDir = `Kayıt yeri: ${data.download_dir}`;
        const dirEl = el('downloadDir');
        if (dirEl && dirEl.textContent !== nextDir) dirEl.textContent = nextDir;
      }
      populateSelects(data.formats, data.qualities);
      const jobs = Array.isArray(data.jobs) ? data.jobs : [];
      hasActive = jobs.some((j) => j.state === 'starting' || j.state === 'downloading' || j.state === 'converting');
      renderJobs(jobs);
      maybeAutoSend(jobs);
    } catch {
      // Sunucu yeniden başlatılırken sessizce bekle
    } finally {
      scheduleStatusPoll(hasActive);
    }
  }

  async function refreshFiles() {
    try {
      const res = await api('/api/files');
      const files = Array.isArray(res.files) ? res.files : [];
      const badge = el('badgeFiles');
      if (badge && badge.textContent !== String(files.length)) badge.textContent = String(files.length);
      const wrap = el('fileList');
      if (!wrap) return;
      if (!files.length) {
        if (state.lastFilesSig !== 'EMPTY') {
          wrap.innerHTML = `<div class="empty"><svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 2h9a2 2 0 0 1 2 2z"/></svg><p>İndirilenler klasöründe henüz medya dosyası yok.</p></div>`;
          state.lastFilesSig = 'EMPTY';
        }
        return;
      }
      const sig = files.map((f) => `${f.path}:${f.size}:${f.mtime}`).join('|');
      if (sig === state.lastFilesSig) return;
      state.lastFilesSig = sig;
      wrap.innerHTML = files.map((f) => {
        const ext = String(f.ext || '').replace('.', '').toUpperCase() || 'DOSYA';
        return `<div class="file-card">
          <div class="file-icon"><span class="badge badge--cyan">${escapeHtml(ext.slice(0, 4))}</span></div>
          <div class="file-info">
            <div class="file-name" title="${escapeHtml(f.name)}">${escapeHtml(f.name)}</div>
            <div class="file-meta">
              <span>${escapeHtml(formatBytes(f.size))}</span>
              ${f.mtime ? `<span>${escapeHtml(formatDateTR(f.mtime))}</span>` : ''}
            </div>
          </div>
          <div class="file-actions">
            <button class="btn btn-sm btn-cyan" data-action="reveal" data-path="${escapeHtml(f.path)}">Finder'da Göster</button>
            <button class="btn btn-sm btn-green" data-action="send-path" data-path="${escapeHtml(f.path)}">Telefona Gönder</button>
            <button class="btn btn-sm btn-danger" data-action="delete" data-path="${escapeHtml(f.path)}" data-name="${escapeHtml(f.name)}">Sil</button>
          </div>
        </div>`;
      }).join('');
    } catch {
      // sessiz geç
    }
  }

  async function refreshHistory() {
    try {
      const res = await api('/api/history');
      const items = Array.isArray(res.history) ? res.history : [];
      const badge = el('badgeHistory');
      if (badge && badge.textContent !== String(items.length)) badge.textContent = String(items.length);
      const clearHistBtn = el('clearHistoryBtn');
      if (clearHistBtn) clearHistBtn.disabled = !items.length;
      const wrap = el('historyList');
      if (!wrap) return;
      if (!items.length) {
        if (state.lastHistorySig !== 'EMPTY') {
          wrap.innerHTML = `<div class="empty"><svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/></svg><p>Henüz indirme geçmişi yok.</p></div>`;
          state.lastHistorySig = 'EMPTY';
        }
        return;
      }
      const sig = items.map((h) => `${h.id}:${h.finished_at}:${h.size || 0}`).join('|');
      if (sig === state.lastHistorySig) return;
      state.lastHistorySig = sig;
      wrap.innerHTML = items.map((h) => {
        const thumb = safeUrl(h.thumbnail);
        const primaryPath = h.filepath || (h.paths && h.paths[0]) || '';
        return `<div class="hist-card">
          ${thumb ? `<img class="hist-thumb" src="${thumb}" alt="">` : `<div class="file-icon"><span class="badge">${escapeHtml(String(h.fmt || '').toUpperCase())}</span></div>`}
          <div class="hist-body">
            <div class="hist-title" title="${escapeHtml(h.title || h.url)}">${escapeHtml(h.title || h.url)}</div>
            <div class="hist-meta">
              <span class="badge badge--purple">${escapeHtml(h.platform || 'Diger')}</span>
              <span class="badge">${escapeHtml(String(h.fmt || '').toUpperCase())}${h.quality && !isAudioFormat(h.fmt) ? ` · ${escapeHtml(h.quality === 'best' ? 'En iyi' : h.quality === '2160' ? '4K' : h.quality + 'p')}` : ''}</span>
              ${h.size ? `<span>${escapeHtml(formatBytes(h.size))}</span>` : ''}
              ${h.finished_at ? `<span>${escapeHtml(formatDateTR(h.finished_at))}</span>` : ''}
            </div>
          </div>
          <div class="hist-actions">
            <button class="btn btn-sm btn-primary" data-action="redownload" data-url="${escapeHtml(h.url)}" data-fmt="${escapeHtml(h.fmt || 'mp4')}" data-quality="${escapeHtml(h.quality || 'best')}" data-title="${escapeHtml(h.title || '')}" data-thumb="${escapeHtml(h.thumbnail || '')}">Tekrar İndir</button>
            ${primaryPath ? `<button class="btn btn-sm btn-cyan" data-action="reveal" data-path="${escapeHtml(primaryPath)}">Finder'da Göster</button>` : ''}
          </div>
        </div>`;
      }).join('');
    } catch {
      // sessiz geç
    }
  }

  function bindEvents() {
    el('urlInput')?.addEventListener('input', schedulePreview);
    el('urlInput')?.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') startDownload();
    });
    el('bulkTextarea')?.addEventListener('input', updateBulkCount);

    const onClipChange = () => {
      updateFormatEstimate();
      if (state.preview && !state.preview.is_playlist) {
        renderFormatTable(state.preview);
      }
    };
    el('clipStart')?.addEventListener('input', onClipChange);
    el('clipEnd')?.addEventListener('input', onClipChange);

    el('formatTableBody')?.addEventListener('click', (e) => {
      const row = e.target.closest('.format-row');
      if (row) applyFormatRowSelection(row);
    });
    el('formatTableBody')?.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' || e.key === ' ') {
        const row = e.target.closest('.format-row');
        if (row) {
          e.preventDefault();
          applyFormatRowSelection(row);
        }
      }
    });

    const adbChip = el('adbChip');
    adbChip?.addEventListener('click', () => refreshAdb(true));
    adbChip?.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' || e.key === ' ') {
        e.preventDefault();
        refreshAdb(true);
      }
    });

    document.addEventListener('click', (e) => {
      const btn = e.target.closest('[data-action]');
      if (!btn) return;
      const action = btn.dataset.action;
      if (action === 'cancel') cancelJob(btn.dataset.id);
      else if (action === 'reveal') revealPath(btn.dataset.path);
      else if (action === 'send-job') sendPhone({ id: btn.dataset.id }, btn);
      else if (action === 'send-path') sendPhone({ path: btn.dataset.path }, btn);
      else if (action === 'delete') deleteFile(btn.dataset.path, btn.dataset.name);
      else if (action === 'toggle-log') {
        const id = btn.dataset.id;
        if (state.openLogs.has(id)) state.openLogs.delete(id);
        else state.openLogs.add(id);
        refreshStatus();
      } else if (action === 'redownload') {
        api('/api/start', {
          method: 'POST',
          body: {
            url: btn.dataset.url,
            fmt: btn.dataset.fmt,
            quality: btn.dataset.quality,
            sponsorblock: Boolean(el('cbSponsorblock')?.checked),
            embed_meta: Boolean(el('cbEmbedMeta')?.checked),
            title: btn.dataset.title,
            thumbnail: btn.dataset.thumb,
          },
        })
          .then(() => {
            showToast('Tekrar indirme başlatıldı', 'success');
            showPanel('queue');
            refreshStatus();
          })
          .catch((err) => showToast(err.message, 'error'));
      }
    });
  }

  window.yt = {
    openFolder,
    setMode,
    pasteFromClipboard,
    previewUrl,
    toggleDrawer,
    startDownload,
    showPanel,
    clearDone,
    clearHistory,
  };

  syncPrefsUI();
  bindEvents();
  setMode('single');
  showPanel('queue');
  refreshStatus();
  refreshFiles();
  refreshHistory();
  refreshAdb(false);

  setInterval(refreshAdb, 8000);
  setInterval(() => {
    if (document.hidden) return;
    if (state.panel === 'files') refreshFiles();
    if (state.panel === 'history') refreshHistory();
  }, 5000);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) scheduleStatusPoll(true);
  });
})();
