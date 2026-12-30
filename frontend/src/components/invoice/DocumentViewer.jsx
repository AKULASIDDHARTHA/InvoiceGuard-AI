import { useEffect, useState } from 'react';
import {
  AlertCircle,
  Download,
  ExternalLink,
  FileText,
  Maximize2,
  RotateCcw,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import { fetchInvoiceFileBlob } from '../../services/invoiceService';
import { LoadingSpinner } from '../common/LoadingSpinner';

const MIN_ZOOM = 50;
const MAX_ZOOM = 250;
const ZOOM_STEP = 25;

export function DocumentViewer({ invoiceId, originalFileName }) {
  const [objectUrl, setObjectUrl] = useState(null);
  const [contentType, setContentType] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [zoom, setZoom] = useState(100);
  const [fitToWidth, setFitToWidth] = useState(true);

  useEffect(() => {
    let active = true;
    let createdUrl = null;

    async function loadDocument() {
      setLoading(true);
      setError(null);
      setObjectUrl(null);
      setContentType('');

      try {
        const { blob, contentType: mime } = await fetchInvoiceFileBlob(invoiceId);
        if (!active) return;
        const typedBlob = new Blob([blob], { type: mime });
        createdUrl = URL.createObjectURL(typedBlob);
        setObjectUrl(createdUrl);
        setContentType(mime);
      } catch (err) {
        if (!active) return;
        setError(err?.message || 'The original invoice document could not be loaded.');
      } finally {
        if (active) setLoading(false);
      }
    }

    loadDocument();

    return () => {
      active = false;
      if (createdUrl) {
        URL.revokeObjectURL(createdUrl);
      }
    };
  }, [invoiceId]);

  const isPdf = contentType === 'application/pdf'
    || (originalFileName && originalFileName.toLowerCase().endsWith('.pdf'));

  function handleZoomIn() {
    setFitToWidth(false);
    setZoom((prev) => Math.min(MAX_ZOOM, prev + ZOOM_STEP));
  }

  function handleZoomOut() {
    setFitToWidth(false);
    setZoom((prev) => Math.max(MIN_ZOOM, prev - ZOOM_STEP));
  }

  function handleResetZoom() {
    setZoom(100);
    setFitToWidth(false);
  }

  function handleFitWidth() {
    setZoom(100);
    setFitToWidth(true);
  }

  function handleDownload() {
    if (!objectUrl) return;
    const link = document.createElement('a');
    link.href = objectUrl;
    link.download = originalFileName || `invoice-${invoiceId}`;
    document.body.appendChild(link);
    link.click();
    link.remove();
  }

  function handleOpenNewTab() {
    if (!objectUrl) return;
    window.open(objectUrl, '_blank', 'noopener,noreferrer');
  }

  return (
    <div className="flex h-full flex-col overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
      {/* Toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 bg-slate-50 px-3 py-2">
        <div className="flex items-center gap-2 min-w-0">
          <FileText className="h-4 w-4 shrink-0 text-slate-500" aria-hidden="true" />
          <span
            className="truncate text-xs font-semibold text-slate-700"
            title={originalFileName || `Invoice #${invoiceId}`}
          >
            Original Document
          </span>
        </div>

        <div className="flex flex-wrap items-center gap-1">
          <button
            type="button"
            onClick={handleZoomOut}
            disabled={!objectUrl || zoom <= MIN_ZOOM}
            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-200/70 disabled:opacity-40"
            title="Zoom out"
            aria-label="Zoom out"
          >
            <ZoomOut className="h-4 w-4" aria-hidden="true" />
          </button>
          <span className="min-w-[44px] text-center text-xs font-medium text-slate-700 tabular-nums">
            {fitToWidth ? 'Fit' : `${zoom}%`}
          </span>
          <button
            type="button"
            onClick={handleZoomIn}
            disabled={!objectUrl || zoom >= MAX_ZOOM}
            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-200/70 disabled:opacity-40"
            title="Zoom in"
            aria-label="Zoom in"
          >
            <ZoomIn className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={handleResetZoom}
            disabled={!objectUrl}
            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-200/70 disabled:opacity-40"
            title="Reset zoom to 100%"
            aria-label="Reset zoom"
          >
            <RotateCcw className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={handleFitWidth}
            disabled={!objectUrl}
            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-200/70 disabled:opacity-40"
            title="Fit to width"
            aria-label="Fit to width"
          >
            <Maximize2 className="h-4 w-4" aria-hidden="true" />
          </button>

          <div className="mx-1 h-4 w-px bg-slate-300" aria-hidden="true" />

          <button
            type="button"
            onClick={handleDownload}
            disabled={!objectUrl}
            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-200/70 disabled:opacity-40"
            title="Download document"
            aria-label="Download document"
          >
            <Download className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={handleOpenNewTab}
            disabled={!objectUrl}
            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-200/70 disabled:opacity-40"
            title="Open in new tab"
            aria-label="Open document in new tab"
          >
            <ExternalLink className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      </div>

      {/* Document Viewport */}
      <div className="relative flex-1 overflow-auto bg-slate-100 min-h-[460px] lg:min-h-0">
        {loading ? (
          <LoadingSpinner label="Loading original document..." fullPage />
        ) : error ? (
          <div className="flex h-full min-h-[360px] flex-col items-center justify-center p-6 text-center">
            <div className="mb-3 flex h-11 w-11 items-center justify-center rounded-full bg-red-100 text-red-700">
              <AlertCircle className="h-5 w-5" aria-hidden="true" />
            </div>
            <p className="text-sm font-semibold text-slate-900">Document unavailable</p>
            <p className="mt-1 max-w-sm text-xs text-slate-600">{error}</p>
          </div>
        ) : isPdf ? (
          <div
            className="h-full w-full"
            style={
              fitToWidth
                ? { width: '100%', height: '100%' }
                : { width: `${zoom}%`, minWidth: '100%', height: `${Math.max(100, zoom)}%` }
            }
          >
            {/* Native browser PDF viewer keeps page navigation & never sends files to third-party services */}
            <iframe
              title={`Original PDF for invoice #${invoiceId}`}
              src={`${objectUrl}#toolbar=1&view=FitH`}
              className="h-full min-h-[420px] w-full bg-white"
            />
          </div>
        ) : (
          <div className="flex min-h-[460px] items-start justify-center p-4">
            <img
              src={objectUrl}
              alt={`Original invoice ${originalFileName || `#${invoiceId}`}`}
              style={
                fitToWidth
                  ? { width: '100%', maxWidth: '100%', height: 'auto' }
                  : { width: `${zoom}%`, maxWidth: 'none', height: 'auto' }
              }
              className="rounded-lg border border-slate-200 bg-white shadow-xs"
            />
          </div>
        )}
      </div>
    </div>
  );
}
