import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  AlertCircle,
  AlertTriangle,
  CloudUpload,
  Copy,
  FileText,
  Image as ImageIcon,
  Info,
  Loader2,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  Trash2,
  Upload,
} from 'lucide-react';
import { toast } from 'sonner';
import {
  notifyInvoiceDataChanged,
  pollInvoiceById,
  retryExtraction,
  uploadInvoice,
} from '../services/invoiceService';

const MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024; // 10 MB
const ALLOWED_EXTENSIONS = ['pdf', 'jpg', 'jpeg', 'png'];
const ALLOWED_MIME_TYPES = ['application/pdf', 'image/jpeg', 'image/png'];
const POLL_INTERVAL_MS = 5000;
const STALLED_JOB_THRESHOLD_SECONDS = 12 * 60; // 12 minutes (> 600s backend Gemini timeout)

function formatElapsed(totalSeconds) {
  const safeSeconds = Math.max(0, Math.floor(totalSeconds));
  const mins = Math.floor(safeSeconds / 60);
  const secs = safeSeconds % 60;
  return mins > 0 ? `${mins}m ${String(secs).padStart(2, '0')}s` : `${secs}s`;
}

function formatFileSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function getFileExtension(filename) {
  if (!filename || !filename.includes('.')) return '';
  return filename.split('.').pop().toLowerCase();
}

function validateSelectedFile(file) {
  if (!file) {
    return 'Please select a file to upload.';
  }
  if (file.size === 0) {
    return 'The selected file is empty. Please choose a valid invoice document.';
  }
  if (file.size > MAX_FILE_SIZE_BYTES) {
    return `File size (${formatFileSize(file.size)}) exceeds the maximum allowed limit of 10 MB.`;
  }
  const extension = getFileExtension(file.name);
  if (!ALLOWED_EXTENSIONS.includes(extension)) {
    return 'Unsupported file extension. Only PDF, JPG, JPEG, and PNG files are allowed.';
  }
  if (file.type && !ALLOWED_MIME_TYPES.includes(file.type.toLowerCase())) {
    return 'Unsupported file type. Only PDF, JPG, JPEG, and PNG documents are allowed.';
  }
  return null;
}

export function UploadInvoicePage() {
  const navigate = useNavigate();
  const fileInputRef = useRef(null);
  const pollTimerRef = useRef(null);
  const requestSeqRef = useRef(0);
  const inFlightRef = useRef(false);
  const mountedRef = useRef(true);

  const [selectedFile, setSelectedFile] = useState(null);
  const [previewUrl, setPreviewUrl] = useState(null);
  const [isDragging, setIsDragging] = useState(false);
  const [validationError, setValidationError] = useState(null);

  const [submitting, setSubmitting] = useState(false);
  const [retrying, setRetrying] = useState(false);
  const [uploadPercent, setUploadPercent] = useState(0);
  const [uploadComplete, setUploadComplete] = useState(false);
  const [polling, setPolling] = useState(false);

  const [apiError, setApiError] = useState(null);
  const [result, setResult] = useState(null);
  const [processingStartedAt, setProcessingStartedAt] = useState(null);
  const [elapsedSeconds, setElapsedSeconds] = useState(0);

  // Create and clean up browser object URL for local document preview
  useEffect(() => {
    if (!selectedFile) {
      setPreviewUrl(null);
      return undefined;
    }
    const url = URL.createObjectURL(selectedFile);
    setPreviewUrl(url);
    return () => {
      URL.revokeObjectURL(url);
    };
  }, [selectedFile]);

  // Track mounted state and ensure polling timer is cleaned up on unmount
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestSeqRef.current += 1;
      if (pollTimerRef.current) {
        clearTimeout(pollTimerRef.current);
      }
    };
  }, []);

  const stopPolling = useCallback(() => {
    if (pollTimerRef.current) {
      clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    setPolling(false);
  }, []);

  const handleTerminalResponse = useCallback(
    (response) => {
      const status = response?.status;

      if (status === 'READY_FOR_APPROVAL') {
        notifyInvoiceDataChanged();
        toast.success('Invoice extracted and validated. Ready for human approval.');
        navigate(`/invoices/${response.id}`);
        return true;
      }

      if (status === 'NEEDS_REVIEW') {
        notifyInvoiceDataChanged();
        toast.warning('Invoice extracted. Some fields require human verification before approval.');
        navigate(`/invoices/${response.id}`);
        return true;
      }

      if (status === 'DUPLICATE') {
        notifyInvoiceDataChanged();
        toast.error('Duplicate invoice detected. Approval is blocked for this record.');
        setApiError(null);
        setResult(response);
        return true;
      }

      if (status === 'EXTRACTION_FAILED') {
        notifyInvoiceDataChanged();
        toast.error('AI extraction failed. You can retry without re-uploading or enter details manually.');
        setApiError(null);
        setResult(response);
        return true;
      }

      return false;
    },
    [navigate]
  );

  // Elapsed timer while extraction is actively PROCESSING
  useEffect(() => {
    const isProcessingStatus =
      result && (result.status === 'PROCESSING' || result.status === 'UPLOADED');
    if (!isProcessingStatus || !processingStartedAt) {
      setElapsedSeconds(0);
      return undefined;
    }

    const update = () => {
      setElapsedSeconds(Math.max(0, Math.floor((Date.now() - processingStartedAt) / 1000)));
    };
    update();
    const timer = setInterval(update, 1000);
    return () => clearInterval(timer);
  }, [result?.status, processingStartedAt]);

  const startBoundedPolling = useCallback(
    (invoiceId, startedTimestamp) => {
      stopPolling();
      setProcessingStartedAt(startedTimestamp || Date.now());
      const pollSeq = requestSeqRef.current;
      setPolling(true);

      const poll = async () => {
        if (!mountedRef.current || pollSeq !== requestSeqRef.current) {
          return;
        }
        try {
          const latest = await pollInvoiceById(invoiceId);
          if (!mountedRef.current || pollSeq !== requestSeqRef.current) {
            return;
          }
          setApiError(null);
          setResult(latest);
          if (handleTerminalResponse(latest)) {
            setPolling(false);
            return;
          }
        } catch (err) {
          if (!mountedRef.current || pollSeq !== requestSeqRef.current) {
            return;
          }
          // Transient poll failure should not falsely declare AI extraction failed
          if (err?.isNetworkError || err?.isTimeout) {
            pollTimerRef.current = setTimeout(poll, POLL_INTERVAL_MS);
            return;
          }
          setPolling(false);
          setApiError(err);
          return;
        }

        // Keep polling every 5 seconds until backend returns a final status or component unmounts
        pollTimerRef.current = setTimeout(poll, POLL_INTERVAL_MS);
      };

      pollTimerRef.current = setTimeout(poll, POLL_INTERVAL_MS);
    },
    [handleTerminalResponse, stopPolling]
  );

  const acceptFile = useCallback((file) => {
    setApiError(null);
    setResult(null);
    setUploadPercent(0);
    setUploadComplete(false);

    const error = validateSelectedFile(file);
    if (error) {
      setValidationError(error);
      setSelectedFile(null);
      return;
    }

    setValidationError(null);
    setSelectedFile(file);
  }, []);

  function handleFileInputChange(event) {
    const file = event.target.files?.[0];
    if (file) {
      acceptFile(file);
    }
    // Reset input value so selecting the same file again still triggers onChange
    event.target.value = '';
  }

  function handleDragOver(event) {
    event.preventDefault();
    event.stopPropagation();
    if (!isDragging) setIsDragging(true);
  }

  function handleDragLeave(event) {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
  }

  function handleDrop(event) {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
    const files = event.dataTransfer?.files;
    if (!files || files.length === 0) return;
    if (files.length > 1) {
      toast.info('Only a single invoice file can be uploaded at a time. Using the first file.');
    }
    acceptFile(files[0]);
  }

  function openFilePicker() {
    if (submitting || retrying) return;
    fileInputRef.current?.click();
  }

  function resetAll() {
    stopPolling();
    setSelectedFile(null);
    setValidationError(null);
    setApiError(null);
    setResult(null);
    setUploadPercent(0);
    setUploadComplete(false);
  }

  async function handleExtractSubmit() {
    if (!selectedFile || inFlightRef.current || submitting || retrying) return;

    const clientError = validateSelectedFile(selectedFile);
    if (clientError) {
      setValidationError(clientError);
      return;
    }

    stopPolling();
    const seq = ++requestSeqRef.current;
    inFlightRef.current = true;
    setSubmitting(true);
    setApiError(null);
    setResult(null);
    setUploadPercent(0);
    setUploadComplete(false);

    try {
      const response = await uploadInvoice(selectedFile, {
        onUploadProgress: (progressEvent) => {
          if (!mountedRef.current || seq !== requestSeqRef.current) return;
          if (progressEvent.total && progressEvent.total > 0) {
            const percent = Math.min(
              100,
              Math.round((progressEvent.loaded * 100) / progressEvent.total)
            );
            setUploadPercent(percent);
            if (percent >= 100) {
              setUploadComplete(true);
            }
          }
        },
      });

      if (!mountedRef.current || seq !== requestSeqRef.current) return;

      setUploadPercent(100);
      setUploadComplete(true);
      notifyInvoiceDataChanged();

      if (!handleTerminalResponse(response)) {
        setResult(response);
        if (response?.id && (response.status === 'PROCESSING' || response.status === 'UPLOADED')) {
          startBoundedPolling(response.id, Date.now());
        }
      }
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      notifyInvoiceDataChanged();
      setApiError(err);
      toast.error(err?.message || 'Upload failed.');
    } finally {
      inFlightRef.current = false;
      if (mountedRef.current) setSubmitting(false);
    }
  }

  async function handleRetryExtraction() {
    if (!result?.id || inFlightRef.current || retrying || submitting) return;

    const targetId = result.id;
    stopPolling();
    const seq = ++requestSeqRef.current;
    inFlightRef.current = true;
    setRetrying(true);
    setApiError(null);

    try {
      const response = await retryExtraction(targetId);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      setApiError(null);
      notifyInvoiceDataChanged();

      if (!handleTerminalResponse(response)) {
        setResult(response);
        if (response?.id && (response.status === 'PROCESSING' || response.status === 'UPLOADED')) {
          startBoundedPolling(response.id, Date.now());
        }
      }
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;

      // Always verify actual latest backend state before declaring extraction failed
      try {
        const latest = await pollInvoiceById(targetId);
        if (!mountedRef.current || seq !== requestSeqRef.current) return;
        notifyInvoiceDataChanged();
        if (latest.status === 'READY_FOR_APPROVAL' || latest.status === 'NEEDS_REVIEW') {
          setApiError(null);
          handleTerminalResponse(latest);
          return;
        }
        setResult(latest);
        if (latest.status === 'PROCESSING' || latest.status === 'UPLOADED') {
          setApiError(null);
          toast.info('Extraction is still running in the background.');
          startBoundedPolling(targetId, Date.now());
          return;
        }
      } catch {
        // Keep the original error below if follow-up status check also fails
      }

      setApiError(err);
      toast.error(err?.message || 'Retry extraction failed.');
    } finally {
      inFlightRef.current = false;
      if (mountedRef.current) setRetrying(false);
    }
  }

  const isPdf = selectedFile && getFileExtension(selectedFile.name) === 'pdf';
  const isBusy = submitting || retrying || polling;

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      {/* Page heading */}
      <div>
        <h2 className="text-xl font-semibold tracking-tight text-slate-900">
          Upload Invoice
        </h2>
        <p className="mt-1 text-sm text-slate-600">
          Upload a supplier invoice to extract and verify its financial details using AI.
        </p>
      </div>

      {/* Hidden single-file input */}
      <input
        ref={fileInputRef}
        type="file"
        accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"
        onChange={handleFileInputChange}
        className="sr-only"
        aria-label="Choose invoice file"
      />

      {/* Result Card: DUPLICATE */}
      {result?.status === 'DUPLICATE' && (
        <div
          role="alert"
          className="rounded-xl border border-red-300 bg-red-50 p-6 shadow-xs"
        >
          <div className="flex items-start gap-3">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-red-100 text-red-700">
              <Copy className="h-5 w-5" aria-hidden="true" />
            </div>
            <div className="min-w-0 flex-1">
              <h3 className="text-base font-semibold text-red-900">
                Duplicate invoice detected
              </h3>
              <p className="mt-1 text-sm text-red-800">
                {result.message ||
                  'An identical invoice file has already been uploaded. This record has been saved as DUPLICATE and cannot be approved.'}
              </p>
              {result.duplicateOfInvoiceId != null && (
                <p className="mt-2 text-sm font-medium text-red-900">
                  Existing invoice ID: #{result.duplicateOfInvoiceId}
                </p>
              )}
              <div className="mt-4 flex flex-wrap items-center gap-2.5">
                {result.duplicateOfInvoiceId != null && (
                  <Link
                    to={`/invoices/${result.duplicateOfInvoiceId}`}
                    className="inline-flex items-center gap-1.5 rounded-lg bg-red-700 px-3.5 py-2 text-sm font-medium text-white hover:bg-red-800"
                  >
                    View existing invoice
                  </Link>
                )}
                <Link
                  to={`/invoices/${result.id}`}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-red-300 bg-white px-3.5 py-2 text-sm font-medium text-red-800 hover:bg-red-100"
                >
                  View duplicate record
                </Link>
                <button
                  type="button"
                  onClick={resetAll}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
                >
                  <Upload className="h-4 w-4" aria-hidden="true" />
                  Upload another invoice
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Result Card: EXTRACTION_FAILED */}
      {result?.status === 'EXTRACTION_FAILED' && (
        <div
          role="alert"
          className="rounded-xl border border-amber-300 bg-amber-50 p-6 shadow-xs"
        >
          <div className="flex items-start gap-3">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-amber-100 text-amber-800">
              <AlertTriangle className="h-5 w-5" aria-hidden="true" />
            </div>
            <div className="min-w-0 flex-1">
              <h3 className="text-base font-semibold text-amber-950">
                Invoice extraction failed
              </h3>
              <p className="mt-1 text-sm text-amber-900">
                {result.message ||
                  'Your file was saved safely, but AI extraction could not complete. Retry extraction without re-uploading the document.'}
              </p>
              <div className="mt-4 flex flex-wrap items-center gap-2.5">
                <button
                  type="button"
                  onClick={handleRetryExtraction}
                  disabled={retrying}
                  className="inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-4 py-2 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-60"
                >
                  <RefreshCw
                    className={`h-4 w-4 ${retrying ? 'animate-spin' : ''}`}
                    aria-hidden="true"
                  />
                  {retrying ? 'Retrying extraction...' : 'Retry Extraction'}
                </button>
                <Link
                  to={`/invoices/${result.id}`}
                  className="inline-flex items-center gap-2 rounded-lg border border-amber-400 bg-white px-4 py-2 text-sm font-medium text-amber-950 hover:bg-amber-100"
                >
                  Enter Details Manually
                </Link>
                <button
                  type="button"
                  onClick={resetAll}
                  disabled={retrying}
                  className="inline-flex items-center gap-2 rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60"
                >
                  Upload Another
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Result Card: PROCESSING / UPLOADED (5-second background polling, elapsed time counter) */}
      {result && (result.status === 'PROCESSING' || result.status === 'UPLOADED') && (
        <div
          role="status"
          aria-live="polite"
          className="rounded-xl border border-blue-200 bg-blue-50 p-6 shadow-xs"
        >
          <div className="flex items-start gap-3">
            {polling ? (
              <Loader2 className="mt-0.5 h-5 w-5 shrink-0 animate-spin text-[#2563EB]" aria-hidden="true" />
            ) : (
              <Info className="mt-0.5 h-5 w-5 shrink-0 text-[#2563EB]" aria-hidden="true" />
            )}
            <div className="flex-1">
              <h3 className="text-sm font-semibold text-blue-950">
                AI is extracting your invoice details. This may take a few minutes.
              </h3>
              <p className="mt-1 text-xs text-blue-900">
                Invoice #{result.id} is running in the background. Elapsed time:{' '}
                <span className="font-semibold tabular-nums">{formatElapsed(elapsedSeconds)}</span>.
                You can leave this page and return later to view the result.
              </p>
              {elapsedSeconds >= STALLED_JOB_THRESHOLD_SECONDS && (
                <p className="mt-2 text-xs font-medium text-amber-900">
                  This job has been running longer than expected. You can recover it from the invoice page if needed.
                </p>
              )}
              <div className="mt-3 flex flex-wrap gap-2">
                <Link
                  to={`/invoices/${result.id}`}
                  className="inline-flex items-center rounded-lg bg-[#2563EB] px-3.5 py-1.5 text-sm font-medium text-white hover:bg-blue-700"
                >
                  Open invoice #{result.id}
                </Link>
                {elapsedSeconds >= STALLED_JOB_THRESHOLD_SECONDS && (
                  <button
                    type="button"
                    onClick={handleRetryExtraction}
                    disabled={retrying}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-amber-400 bg-white px-3.5 py-1.5 text-sm font-medium text-amber-900 hover:bg-amber-100"
                  >
                    <RefreshCw className={`h-3.5 w-3.5 ${retrying ? 'animate-spin' : ''}`} aria-hidden="true" />
                    Recover Extraction
                  </button>
                )}
                <Link
                  to="/invoices"
                  className="inline-flex items-center rounded-lg border border-blue-300 bg-white px-3.5 py-1.5 text-sm font-medium text-blue-800 hover:bg-blue-100"
                >
                  View All Invoices
                </Link>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Client-side inline validation error */}
      {validationError && (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-600" aria-hidden="true" />
          <span>{validationError}</span>
        </div>
      )}

      {/* API / network / timeout error */}
      {apiError && (
        <div
          role="alert"
          className="rounded-xl border border-red-200 bg-red-50 px-5 py-4 text-sm text-red-900"
        >
          <div className="flex items-start gap-3">
            <AlertCircle className="mt-0.5 h-5 w-5 shrink-0 text-red-600" aria-hidden="true" />
            <div className="flex-1">
              <p className="font-semibold">
                {apiError.isFrontendTimeout
                  ? 'Request timed out in browser'
                  : apiError.isTimeout
                  ? 'AI request timed out'
                  : apiError.errorCategory === 'quota'
                  ? 'AI quota exhausted'
                  : apiError.errorCategory === 'rate_limit'
                  ? 'Temporary AI rate limit reached'
                  : apiError.errorCategory === 'auth_config'
                  ? 'AI configuration error'
                  : apiError.errorCategory === 'service_unavailable'
                  ? 'AI service temporarily unavailable'
                  : apiError.isNetworkError
                  ? 'Backend unavailable'
                  : 'Upload or extraction error'}
              </p>
              <p className="mt-1 text-red-800">{apiError.message}</p>
              {apiError.isTimeout && (
                <p className="mt-1 text-xs text-red-800">
                  Avoid re-uploading immediately in case the invoice was already saved. Check invoice history first.
                </p>
              )}
              <div className="mt-3 flex flex-wrap gap-2">
                <Link
                  to="/invoices"
                  className="inline-flex items-center rounded-lg border border-red-300 bg-white px-3 py-1.5 text-xs font-medium text-red-800 hover:bg-red-100"
                >
                  Check Invoice History
                </Link>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Main drag-and-drop card (hidden only when duplicate/failed result card takes focus) */}
      {!result && (
        <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-xs">
          {!selectedFile ? (
            <div
              onDragOver={handleDragOver}
              onDragLeave={handleDragLeave}
              onDrop={handleDrop}
              onClick={openFilePicker}
              onKeyDown={(event) => {
                if (event.key === 'Enter' || event.key === ' ') {
                  event.preventDefault();
                  openFilePicker();
                }
              }}
              role="button"
              tabIndex={0}
              aria-label="Drag and drop your invoice here or press Enter to browse files"
              className={`flex cursor-pointer flex-col items-center justify-center rounded-xl border-2 border-dashed px-6 py-14 text-center transition-colors ${
                isDragging
                  ? 'border-[#2563EB] bg-blue-50/80'
                  : 'border-blue-300 bg-blue-50/30 hover:border-[#2563EB] hover:bg-blue-50/60'
              }`}
            >
              <div className="mb-4 flex h-14 w-14 items-center justify-center rounded-full bg-blue-100 text-[#2563EB]">
                <CloudUpload className="h-7 w-7" aria-hidden="true" />
              </div>
              <p className="text-base font-semibold text-slate-900">
                Drag and drop your invoice here
              </p>
              <p className="mt-1 text-sm text-slate-600">
                or select a document from your computer
              </p>
              <button
                type="button"
                onClick={(event) => {
                  event.stopPropagation();
                  openFilePicker();
                }}
                className="mt-5 inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-5 py-2.5 text-sm font-medium text-white shadow-xs transition-colors hover:bg-blue-700"
              >
                <Upload className="h-4 w-4" aria-hidden="true" />
                Browse Files
              </button>
              <p className="mt-4 text-xs text-slate-500">
                Supported formats: <span className="font-medium text-slate-700">PDF, JPG, JPEG, PNG</span> · Maximum file size:{' '}
                <span className="font-medium text-slate-700">10 MB</span>
              </p>
            </div>
          ) : (
            <div className="space-y-5">
              {/* Selected file summary */}
              <div className="flex flex-col gap-4 rounded-xl border border-slate-200 bg-slate-50 p-4 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-lg bg-blue-100 text-[#2563EB]">
                    {isPdf ? (
                      <FileText className="h-5 w-5" aria-hidden="true" />
                    ) : (
                      <ImageIcon className="h-5 w-5" aria-hidden="true" />
                    )}
                  </div>
                  <div className="min-w-0">
                    <p className="truncate text-sm font-semibold text-slate-900" title={selectedFile.name}>
                      {selectedFile.name}
                    </p>
                    <p className="text-xs text-slate-600">
                      {formatFileSize(selectedFile.size)} · {getFileExtension(selectedFile.name).toUpperCase()}
                    </p>
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                  <button
                    type="button"
                    onClick={openFilePicker}
                    disabled={isBusy}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
                  >
                    <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                    Replace file
                  </button>
                  <button
                    type="button"
                    onClick={resetAll}
                    disabled={isBusy}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-red-200 bg-white px-3 py-1.5 text-xs font-medium text-red-700 hover:bg-red-50 disabled:opacity-50"
                  >
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                    Remove file
                  </button>
                </div>
              </div>

              {/* Local document preview */}
              {previewUrl && (
                <div className="overflow-hidden rounded-xl border border-slate-200 bg-slate-100">
                  {isPdf ? (
                    <iframe
                      title={`Preview of ${selectedFile.name}`}
                      src={previewUrl}
                      className="h-[380px] w-full bg-white"
                    />
                  ) : (
                    <div className="flex max-h-[380px] items-center justify-center overflow-auto bg-slate-100 p-4">
                      <img
                        src={previewUrl}
                        alt={`Preview of ${selectedFile.name}`}
                        className="max-h-[348px] rounded-lg border border-slate-200 bg-white object-contain shadow-xs"
                      />
                    </div>
                  )}
                </div>
              )}

              {/* Upload progress / AI processing state */}
              {submitting && (
                <div
                  role="status"
                  aria-live="polite"
                  className="rounded-xl border border-blue-200 bg-blue-50 p-4"
                >
                  <div className="flex items-center gap-3">
                    <Loader2 className="h-5 w-5 shrink-0 animate-spin text-[#2563EB]" aria-hidden="true" />
                    <div className="flex-1">
                      <p className="text-sm font-semibold text-blue-950">
                        {uploadComplete
                          ? 'File uploaded — waiting for AI extraction and validation...'
                          : `Uploading document (${uploadPercent}%)...`}
                      </p>
                      <p className="mt-0.5 text-xs text-blue-800">
                        AI extraction and validation may take up to two minutes depending on document complexity. Please keep this tab open.
                      </p>
                    </div>
                  </div>
                  {!uploadComplete && (
                    <div className="mt-3 h-2 w-full overflow-hidden rounded-full bg-blue-200">
                      <div
                        className="h-full rounded-full bg-[#2563EB] transition-all duration-150"
                        style={{ width: `${uploadPercent}%` }}
                      />
                    </div>
                  )}
                </div>
              )}

              {/* Primary submit button */}
              <div className="flex items-center justify-end gap-3">
                <button
                  type="button"
                  onClick={handleExtractSubmit}
                  disabled={isBusy}
                  className="inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-5 py-2.5 text-sm font-medium text-white shadow-xs transition-colors hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-60"
                >
                  {submitting ? (
                    <>
                      <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
                      Processing Invoice...
                    </>
                  ) : (
                    <>
                      <Sparkles className="h-4 w-4" aria-hidden="true" />
                      Extract Invoice Data
                    </>
                  )}
                </button>
              </div>
            </div>
          )}
        </div>
      )}

      {/* Three informational cards */}
      <section aria-label="How invoice processing works" className="grid grid-cols-1 gap-4 md:grid-cols-3">
        <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
          <div className="mb-2.5 flex h-9 w-9 items-center justify-center rounded-lg bg-blue-50 text-[#2563EB]">
            <Upload className="h-4 w-4" aria-hidden="true" />
          </div>
          <h3 className="text-sm font-semibold text-slate-900">Upload Document</h3>
          <p className="mt-1 text-xs text-slate-600">
            Upload a PDF or scanned invoice.
          </p>
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
          <div className="mb-2.5 flex h-9 w-9 items-center justify-center rounded-lg bg-indigo-50 text-indigo-700">
            <Sparkles className="h-4 w-4" aria-hidden="true" />
          </div>
          <h3 className="text-sm font-semibold text-slate-900">AI Extraction</h3>
          <p className="mt-1 text-xs text-slate-600">
            Extract supplier details, line items and totals.
          </p>
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
          <div className="mb-2.5 flex h-9 w-9 items-center justify-center rounded-lg bg-emerald-50 text-emerald-700">
            <ShieldCheck className="h-4 w-4" aria-hidden="true" />
          </div>
          <h3 className="text-sm font-semibold text-slate-900">Human Verification</h3>
          <p className="mt-1 text-xs text-slate-600">
            Review flagged fields before approval.
          </p>
        </div>
      </section>

      {/* External AI notice */}
      <div className="flex items-start gap-2.5 rounded-xl border border-slate-200 bg-slate-50 px-4 py-3 text-xs text-slate-600">
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-slate-500" aria-hidden="true" />
        <p>
          Documents uploaded here are processed by an external AI service (Google Gemini) via the backend server. Only use synthetic or non-sensitive sample invoices in this demonstration environment.
        </p>
      </div>
    </div>
  );
}
