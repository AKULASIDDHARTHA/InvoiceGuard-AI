import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  Copy,
  FileText,
  History,
  Loader2,
  Pencil,
  RefreshCw,
  RotateCcw,
  Save,
  ShieldCheck,
  XCircle,
} from 'lucide-react';
import { toast } from 'sonner';
import {
  acknowledgeWarning,
  approveInvoice,
  getAuditLogs,
  getInvoiceById,
  notifyInvoiceDataChanged,
  pollInvoiceById,
  rejectInvoice,
  retryExtraction,
  updateInvoice,
  validateInvoice,
} from '../services/invoiceService';
import { StatusBadge } from '../components/common/StatusBadge';
import { LoadingSpinner } from '../components/common/LoadingSpinner';
import { ErrorState } from '../components/common/ErrorState';
import { ConfirmDialog } from '../components/common/ConfirmDialog';
import { DocumentViewer } from '../components/invoice/DocumentViewer';
import { ValidatedInput } from '../components/invoice/ValidatedInput';
import { LineItemsEditor } from '../components/invoice/LineItemsEditor';
import { FinancialSummaryCard } from '../components/invoice/FinancialSummaryCard';
import { ValidationIssuesPanel } from '../components/invoice/ValidationIssuesPanel';
import { AuditHistoryDrawer } from '../components/invoice/AuditHistoryDrawer';
import {
  AcknowledgeWarningModal,
  ApproveInvoiceModal,
  RejectInvoiceModal,
} from '../components/invoice/ReviewModals';
import { formatDateTime } from '../utils/formatters';
import { formatInputDecimal, toNullableDecimal } from '../utils/decimalHelpers';

const POLL_INTERVAL_MS = 5000;
const STALLED_JOB_THRESHOLD_SECONDS = 12 * 60; // 12 minutes (> 600s backend timeout)

function formatElapsed(totalSeconds) {
  const safeSeconds = Math.max(0, Math.floor(totalSeconds));
  const mins = Math.floor(safeSeconds / 60);
  const secs = safeSeconds % 60;
  return mins > 0 ? `${mins}m ${String(secs).padStart(2, '0')}s` : `${secs}s`;
}

function getStartedTimestamp(invoice) {
  const ref = invoice?.updatedAt || invoice?.createdAt;
  if (!ref) return Date.now();
  const parsed = new Date(ref).getTime();
  return Number.isNaN(parsed) ? Date.now() : parsed;
}

function invoiceToForm(invoice) {
  return {
    vendorName: invoice?.vendorName ?? '',
    invoiceNumber: invoice?.invoiceNumber ?? '',
    invoiceDate: invoice?.invoiceDate ?? '',
    dueDate: invoice?.dueDate ?? '',
    currency: invoice?.currency ?? '',
    subtotal: formatInputDecimal(invoice?.subtotal),
    taxAmount: formatInputDecimal(invoice?.taxAmount),
    discountAmount: formatInputDecimal(invoice?.discountAmount),
    totalAmount: formatInputDecimal(invoice?.totalAmount),
  };
}

function itemsToEditable(lineItems) {
  if (!Array.isArray(lineItems)) return [];
  return lineItems.map((item, idx) => ({
    _clientKey: item.id != null ? `db-${item.id}` : `idx-${idx}`,
    id: item.id ?? null,
    description: item.description ?? '',
    quantity: formatInputDecimal(item.quantity),
    unitPrice: formatInputDecimal(item.unitPrice),
    totalPrice: formatInputDecimal(item.totalPrice),
  }));
}

function serializeState(form, items) {
  return JSON.stringify({
    form,
    items: items.map((i) => ({
      id: i.id ?? null,
      description: i.description ?? '',
      quantity: i.quantity ?? '',
      unitPrice: i.unitPrice ?? '',
      totalPrice: i.totalPrice ?? '',
    })),
  });
}

export function InvoiceDetailPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const pollTimerRef = useRef(null);
  const requestSeqRef = useRef(0);
  const mountedRef = useRef(true);

  const [invoice, setInvoice] = useState(null);
  const [form, setForm] = useState(invoiceToForm(null));
  const [lineItems, setLineItems] = useState([]);
  const [originalForm, setOriginalForm] = useState(invoiceToForm(null));
  const [originalSnapshot, setOriginalSnapshot] = useState('');
  const [rejectionReason, setRejectionReason] = useState(null);

  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [actionError, setActionError] = useState(null);
  const [actionErrorCategory, setActionErrorCategory] = useState(null);
  const [conflictDetected, setConflictDetected] = useState(false);

  const [saving, setSaving] = useState(false);
  const [validating, setValidating] = useState(false);
  const [approving, setApproving] = useState(false);
  const [rejecting, setRejecting] = useState(false);
  const [retrying, setRetrying] = useState(false);
  const [ackingIssue, setAckingIssue] = useState(false);
  const [polling, setPolling] = useState(false);
  const [elapsedSeconds, setElapsedSeconds] = useState(0);

  const [mobileTab, setMobileTab] = useState('details'); // 'document' | 'details'
  const [auditOpen, setAuditOpen] = useState(false);
  const [approveModalOpen, setApproveModalOpen] = useState(false);
  const [rejectModalOpen, setRejectModalOpen] = useState(false);
  const [issueToAck, setIssueToAck] = useState(null);
  const [confirmLeaveOpen, setConfirmLeaveOpen] = useState(false);

  const applyInvoiceData = useCallback((data) => {
    const nextForm = invoiceToForm(data);
    const nextItems = itemsToEditable(data?.lineItems);
    setInvoice(data);
    setForm(nextForm);
    setLineItems(nextItems);
    setOriginalForm(nextForm);
    setOriginalSnapshot(serializeState(nextForm, nextItems));
    setConflictDetected(false);
    setActionError(null);
    setActionErrorCategory(null);
  }, []);

  const stopPolling = useCallback(() => {
    if (pollTimerRef.current) {
      clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    setPolling(false);
  }, []);

  const loadRejectionReason = useCallback(async (invoiceId) => {
    try {
      const logs = await getAuditLogs(invoiceId);
      const latestReject = [...(Array.isArray(logs) ? logs : [])]
        .reverse()
        .find((entry) => entry.action === 'REJECTED');
      if (latestReject?.newValue) {
        setRejectionReason(latestReject.newValue.replace(/^REJECTED:\s*/i, ''));
      } else {
        setRejectionReason(null);
      }
    } catch {
      setRejectionReason(null);
    }
  }, []);

  const loadInvoice = useCallback(async () => {
    stopPolling();
    const seq = ++requestSeqRef.current;
    setLoading(true);
    setLoadError(null);
    setActionError(null);
    setActionErrorCategory(null);
    setRejectionReason(null);

    try {
      const data = await getInvoiceById(id);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      applyInvoiceData(data);
      if (data?.status === 'REJECTED') {
        loadRejectionReason(data.id);
      }
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      setLoadError(err);
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) {
        setLoading(false);
      }
    }
  }, [id, applyInvoiceData, loadRejectionReason, stopPolling]);

  useEffect(() => {
    mountedRef.current = true;
    loadInvoice();
    return () => {
      mountedRef.current = false;
      requestSeqRef.current += 1;
      stopPolling();
    };
  }, [loadInvoice, stopPolling]);

  // Live elapsed time counter while status is PROCESSING or UPLOADED
  useEffect(() => {
    if (!invoice || (invoice.status !== 'PROCESSING' && invoice.status !== 'UPLOADED')) {
      setElapsedSeconds(0);
      return undefined;
    }
    const startTs = getStartedTimestamp(invoice);
    const update = () => {
      setElapsedSeconds(Math.max(0, Math.floor((Date.now() - startTs) / 1000)));
    };
    update();
    const timer = setInterval(update, 1000);
    return () => clearInterval(timer);
  }, [invoice?.status, invoice?.updatedAt, invoice?.createdAt]);

  // Continuous 5-second polling while invoice is PROCESSING or UPLOADED.
  // Never cancels after 2 minutes; stops only on final status or component unmount.
  useEffect(() => {
    if (!invoice || (invoice.status !== 'PROCESSING' && invoice.status !== 'UPLOADED')) {
      stopPolling();
      return undefined;
    }

    const pollSeq = requestSeqRef.current;
    setPolling(true);

    const poll = async () => {
      if (!mountedRef.current || pollSeq !== requestSeqRef.current) return;
      try {
        const latest = await pollInvoiceById(invoice.id);
        if (!mountedRef.current || pollSeq !== requestSeqRef.current) return;
        if (latest.status !== 'PROCESSING' && latest.status !== 'UPLOADED') {
          applyInvoiceData(latest);
          notifyInvoiceDataChanged();
          setPolling(false);
          if (latest.status === 'READY_FOR_APPROVAL') {
            toast.success('AI extraction and validation completed. Ready for approval.');
          } else if (latest.status === 'NEEDS_REVIEW') {
            toast.warning('AI extraction completed. Some fields require human review.');
          } else if (latest.status === 'EXTRACTION_FAILED') {
            toast.error('AI extraction failed. Check details in the banner.');
          }
          return;
        }
      } catch {
        // Keep polling gracefully on transient network hiccups
      }

      if (mountedRef.current && pollSeq === requestSeqRef.current) {
        pollTimerRef.current = setTimeout(poll, POLL_INTERVAL_MS);
      }
    };

    pollTimerRef.current = setTimeout(poll, POLL_INTERVAL_MS);
    return () => stopPolling();
  }, [invoice?.id, invoice?.status, applyInvoiceData, stopPolling]);

  const isDirty = useMemo(() => {
    if (!invoice) return false;
    return serializeState(form, lineItems) !== originalSnapshot;
  }, [invoice, form, lineItems, originalSnapshot]);

  // Browser tab close/refresh warning when unsaved changes exist
  useEffect(() => {
    if (!isDirty) return undefined;
    function handleBeforeUnload(event) {
      event.preventDefault();
      event.returnValue = '';
    }
    window.addEventListener('beforeunload', handleBeforeUnload);
    return () => window.removeEventListener('beforeunload', handleBeforeUnload);
  }, [isDirty]);

  const status = invoice?.status;
  const isReadOnly =
    status === 'APPROVED' || status === 'REJECTED' || status === 'PROCESSING';
  const isBusy = saving || validating || approving || rejecting || retrying || ackingIssue;

  const validationResult = invoice?.validationResult || null;
  const rawIssues = validationResult?.validationIssues ?? invoice?.validationIssues ?? [];
  const isProcessing = status === 'PROCESSING' || status === 'UPLOADED';

  // Keep extraction failure message strictly for the dedicated EXTRACTION_FAILED banner;
  // never show stale EXTRACTION_FAILED issues while PROCESSING or repeat them in Critical Errors.
  const extractionFailureIssue = useMemo(
    () =>
      status === 'EXTRACTION_FAILED'
        ? rawIssues.find((i) => !i.resolved && i.issueCode === 'EXTRACTION_FAILED') || null
        : null,
    [status, rawIssues]
  );

  const visibleIssues = useMemo(() => {
    if (isProcessing) {
      return [];
    }
    return rawIssues.filter((i) => i.issueCode !== 'EXTRACTION_FAILED');
  }, [isProcessing, rawIssues]);

  const errorCount = useMemo(
    () => visibleIssues.filter((i) => !i.resolved && i.severity === 'ERROR').length,
    [visibleIssues]
  );
  const warningCount = useMemo(
    () => visibleIssues.filter((i) => !i.resolved && i.severity === 'WARNING').length,
    [visibleIssues]
  );
  const allIssues = visibleIssues;

  const canApprove =
    status === 'READY_FOR_APPROVAL' &&
    errorCount === 0 &&
    warningCount === 0 &&
    !isDirty &&
    !isBusy &&
    !conflictDetected;

  const approvalDisabledReason = useMemo(() => {
    if (status === 'APPROVED') return 'This invoice is already approved.';
    if (status === 'REJECTED') return 'Rejected invoices cannot be approved.';
    if (status === 'DUPLICATE') return 'Duplicate invoices cannot be approved.';
    if (status === 'EXTRACTION_FAILED') {
      return isDirty
        ? 'Save your manual entry below to run validation and duplicate checks.'
        : 'Enter invoice details manually and save, or retry AI extraction.';
    }
    if (status === 'PROCESSING' || status === 'UPLOADED') return 'Wait for AI extraction and validation to complete.';
    if (conflictDetected) return 'Reload the latest version to resolve the concurrent modification conflict.';
    if (isDirty) return 'Save or cancel unsaved changes before approving.';
    if (errorCount > 0) return `Resolve ${errorCount} blocking validation error(s) first.`;
    if (warningCount > 0) return `Resolve or acknowledge ${warningCount} warning(s) first.`;
    if (status !== 'READY_FOR_APPROVAL') return 'Run validation to confirm this invoice is ready for approval.';
    return null;
  }, [status, conflictDetected, isDirty, errorCount, warningCount]);

  function issuesForField(fieldName) {
    return allIssues.filter((issue) => issue.fieldName === fieldName);
  }

  function handleFieldChange(field, value) {
    setForm((prev) => ({ ...prev, [field]: value }));
  }

  function handleJumpToField(fieldName) {
    setMobileTab('details');
    if (!fieldName) return;
    const targetId = fieldName.startsWith('lineItems')
      ? 'section-lineItems'
      : `field-${fieldName}`;
    setTimeout(() => {
      const el = document.getElementById(targetId);
      if (el) {
        el.scrollIntoView({ behavior: 'smooth', block: 'center' });
        if (typeof el.focus === 'function') {
          el.focus();
        }
      }
    }, 50);
  }

  function handleBackClick() {
    if (isDirty) {
      setConfirmLeaveOpen(true);
    } else {
      navigate('/invoices');
    }
  }

  function handleCancelChanges() {
    if (!invoice) return;
    const restoredForm = invoiceToForm(invoice);
    const restoredItems = itemsToEditable(invoice.lineItems);
    setForm(restoredForm);
    setLineItems(restoredItems);
    setActionError(null);
    toast.info('Unsaved changes discarded.');
  }

  async function handleSaveCorrections() {
    if (!invoice || isReadOnly || isBusy) return;
    stopPolling();
    const seq = ++requestSeqRef.current;
    setSaving(true);
    setActionError(null);
    setActionErrorCategory(null);

    try {
      const payload = {
        version: invoice.version,
        vendorName: form.vendorName.trim() || null,
        invoiceNumber: form.invoiceNumber.trim() || null,
        invoiceDate: form.invoiceDate || null,
        dueDate: form.dueDate || null,
        currency: form.currency.trim() || null,
        subtotal: toNullableDecimal(form.subtotal),
        taxAmount: toNullableDecimal(form.taxAmount),
        discountAmount: toNullableDecimal(form.discountAmount),
        totalAmount: toNullableDecimal(form.totalAmount),
        lineItems: lineItems.map((item) => ({
          id: item.id ?? null,
          description: item.description.trim() || null,
          quantity: toNullableDecimal(item.quantity),
          unitPrice: toNullableDecimal(item.unitPrice),
          totalPrice: toNullableDecimal(item.totalPrice),
        })),
      };

      const updated = await updateInvoice(invoice.id, payload);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      applyInvoiceData(updated);
      notifyInvoiceDataChanged();
      toast.success('Corrections saved and invoice revalidated.');
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      if (err?.isConflict) {
        setConflictDetected(true);
      }
      setActionError(err?.message || 'Failed to save corrections.');
      setActionErrorCategory(err?.errorCategory || null);
      toast.error(err?.message || 'Failed to save corrections.');
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) setSaving(false);
    }
  }

  async function handleRevalidate() {
    if (!invoice || isBusy) return;
    if (isDirty) {
      toast.warning('Save your unsaved changes before running validation.');
      return;
    }
    stopPolling();
    const seq = ++requestSeqRef.current;
    setValidating(true);
    setActionError(null);
    setActionErrorCategory(null);

    try {
      const result = await validateInvoice(invoice.id);
      const refreshed = await getInvoiceById(invoice.id);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      applyInvoiceData({ ...refreshed, validationResult: result });
      notifyInvoiceDataChanged();
      toast.success('Validation completed.');
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      setActionError(err?.message || 'Validation failed.');
      setActionErrorCategory(err?.errorCategory || null);
      toast.error(err?.message || 'Validation failed.');
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) setValidating(false);
    }
  }

  async function handleAcknowledgeConfirm(reason) {
    if (!invoice || !issueToAck || ackingIssue) return;
    stopPolling();
    const seq = ++requestSeqRef.current;
    setAckingIssue(true);
    setActionError(null);
    setActionErrorCategory(null);

    try {
      await acknowledgeWarning(invoice.id, issueToAck.id, {
        reason,
        version: invoice.version,
      });
      setIssueToAck(null);
      const refreshed = await getInvoiceById(invoice.id);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      applyInvoiceData(refreshed);
      notifyInvoiceDataChanged();
      toast.success('Warning acknowledged and recorded in audit trail.');
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      if (err?.isConflict) {
        setConflictDetected(true);
      }
      setActionError(err?.message || 'Could not acknowledge warning.');
      setActionErrorCategory(err?.errorCategory || null);
      toast.error(err?.message || 'Could not acknowledge warning.');
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) setAckingIssue(false);
    }
  }

  async function handleApproveConfirm() {
    if (!invoice || approving) return;
    stopPolling();
    const seq = ++requestSeqRef.current;
    setApproving(true);
    setActionError(null);
    setActionErrorCategory(null);

    try {
      const approved = await approveInvoice(invoice.id, invoice.version);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      applyInvoiceData(approved);
      notifyInvoiceDataChanged();
      setApproveModalOpen(false);
      toast.success('Invoice approved and recorded in audit history.');
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      setApproveModalOpen(false);
      if (err?.isConflict) {
        setConflictDetected(true);
      }
      setActionError(err?.message || 'Approval failed.');
      setActionErrorCategory(err?.errorCategory || null);
      toast.error(err?.message || 'Approval failed.');
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) setApproving(false);
    }
  }

  async function handleRejectConfirm(reason) {
    if (!invoice || rejecting) return;
    stopPolling();
    const seq = ++requestSeqRef.current;
    setRejecting(true);
    setActionError(null);
    setActionErrorCategory(null);

    try {
      const rejected = await rejectInvoice(invoice.id, reason, invoice.version);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      applyInvoiceData(rejected);
      notifyInvoiceDataChanged();
      setRejectionReason(reason);
      setRejectModalOpen(false);
      toast.success('Invoice rejected and recorded in audit history.');
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;
      setRejectModalOpen(false);
      if (err?.isConflict) {
        setConflictDetected(true);
      }
      setActionError(err?.message || 'Rejection failed.');
      setActionErrorCategory(err?.errorCategory || null);
      toast.error(err?.message || 'Rejection failed.');
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) setRejecting(false);
    }
  }

  async function handleRetryExtraction() {
    if (!invoice || retrying) return;
    const targetId = invoice.id;
    const hadUnsavedEdits = isDirty;
    stopPolling();
    const seq = ++requestSeqRef.current;
    setRetrying(true);
    setActionError(null);
    setActionErrorCategory(null);

    try {
      const updated = await retryExtraction(targetId);
      if (!mountedRef.current || seq !== requestSeqRef.current) return;

      // Refresh full invoice details + validation results from backend
      let latest = updated;
      try {
        latest = await getInvoiceById(targetId);
      } catch {
        // Fall back to retry response payload if follow-up GET fails
      }
      if (!mountedRef.current || seq !== requestSeqRef.current) return;

      applyInvoiceData(latest);
      notifyInvoiceDataChanged();

      if (latest.status === 'PROCESSING' || latest.status === 'UPLOADED') {
        toast.info('AI is extracting your invoice details in the background.');
      } else if (latest.status === 'READY_FOR_APPROVAL') {
        toast.success('Extraction succeeded and validation passed. Ready for approval.');
      } else if (latest.status === 'NEEDS_REVIEW') {
        toast.warning('Extraction succeeded. Some fields require human review.');
      } else if (latest.status === 'DUPLICATE') {
        toast.error('Duplicate invoice detected after extraction.');
      } else if (latest.status === 'EXTRACTION_FAILED') {
        toast.error('AI extraction failed. Check the banner for details.');
      }
    } catch (err) {
      if (!mountedRef.current || seq !== requestSeqRef.current) return;

      // Always fetch the latest backend record after a retry failure/timeout so:
      // 1) We never falsely claim failure if the backend actually completed extraction.
      // 2) invoice.version stays up to date (backend bumps version on PROCESSING and EXTRACTION_FAILED).
      try {
        const latest = await getInvoiceById(targetId);
        if (!mountedRef.current || seq !== requestSeqRef.current) return;
        notifyInvoiceDataChanged();

        if (latest.status === 'READY_FOR_APPROVAL' || latest.status === 'NEEDS_REVIEW') {
          applyInvoiceData(latest);
          toast.success(
            latest.status === 'READY_FOR_APPROVAL'
              ? 'Extraction completed successfully. Ready for approval.'
              : 'Extraction completed. Review the flagged validation warnings.'
          );
          return;
        }

        if (latest.status === 'PROCESSING' || latest.status === 'UPLOADED') {
          applyInvoiceData(latest);
          toast.info('Extraction is still running on the server. Monitoring status...');
          return;
        }

        if (!hadUnsavedEdits) {
          applyInvoiceData(latest);
        } else {
          // Keep clerk's unsaved manual edits while syncing latest server status/version/issues
          setInvoice(latest);
        }
      } catch {
        // Keep original error if follow-up status check fails
      }

      setActionError(err?.message || 'Retry extraction failed.');
      setActionErrorCategory(err?.errorCategory || null);
      toast.error(err?.message || 'Retry extraction failed.');
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) setRetrying(false);
    }
  }

  function getErrorBannerTitle() {
    if (conflictDetected) return 'Concurrent modification conflict (HTTP 409)';
    switch (actionErrorCategory) {
      case 'quota':
        return 'AI quota exhausted';
      case 'rate_limit':
        return 'Temporary AI rate limit reached';
      case 'service_unavailable':
        return 'AI service temporarily unavailable';
      case 'frontend_timeout':
        return 'Browser request timed out';
      case 'timeout':
        return 'AI request timed out';
      case 'auth_config':
        return 'AI configuration error';
      case 'network':
        return 'Backend unavailable';
      default:
        return 'Action could not be completed';
    }
  }

  if (loading) {
    return (
      <div className="rounded-xl border border-slate-200 bg-white">
        <LoadingSpinner label="Loading invoice details..." fullPage />
      </div>
    );
  }

  if (loadError) {
    return (
      <div className="space-y-4">
        <Link
          to="/invoices"
          className="inline-flex items-center gap-1.5 text-sm font-medium text-slate-600 hover:text-slate-900"
        >
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
          Back to invoices
        </Link>
        <ErrorState
          title={loadError.status === 404 ? 'Invoice not found' : 'Unable to load invoice'}
          message={loadError.message}
          onRetry={loadError.status === 404 ? null : loadInvoice}
        />
      </div>
    );
  }

  if (!invoice) return null;

  return (
    <div className="relative flex flex-col gap-5">
      {/* Compact Page Header */}
      <div className="relative z-0 flex flex-col gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs lg:flex-row lg:items-center lg:justify-between">
        <div className="min-w-0 space-y-1">
          <div className="flex flex-wrap items-center gap-2.5">
            <button
              type="button"
              onClick={handleBackClick}
              className="inline-flex items-center gap-1 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              Back to invoices
            </button>
            <StatusBadge status={status} />
            {isDirty && (
              <span className="inline-flex items-center gap-1 rounded-full border border-blue-200 bg-blue-50 px-2.5 py-0.5 text-xs font-medium text-[#2563EB]">
                <Pencil className="h-3 w-3" aria-hidden="true" />
                Unsaved changes
              </span>
            )}
          </div>

          <div className="flex flex-wrap items-baseline gap-x-3 gap-y-0.5">
            <h2 className="text-lg font-semibold text-slate-900">
              {invoice.invoiceNumber ? `Invoice ${invoice.invoiceNumber}` : `Invoice #${invoice.id}`}
            </h2>
            <span className="truncate text-xs text-slate-500" title={invoice.originalFileName}>
              {invoice.originalFileName || '—'}
            </span>
          </div>

          <p className="text-xs text-slate-500">
            Last updated: {formatDateTime(invoice.updatedAt || invoice.createdAt)}
            {invoice.version != null && ` · Version ${invoice.version}`}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 shrink-0">
          {/* Compact validation summary pills (hidden while PROCESSING so stale counts never mislead) */}
          {isProcessing ? (
            <div className="flex items-center gap-1.5 rounded-lg border border-blue-200 bg-blue-50 px-3 py-1.5 text-xs font-medium text-blue-800">
              <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />
              <span>Extraction in progress</span>
            </div>
          ) : (
            <div className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs">
              <span className={errorCount > 0 ? 'font-semibold text-red-700' : 'text-slate-600'}>
                {errorCount} Error{errorCount === 1 ? '' : 's'}
              </span>
              <span className="text-slate-300">|</span>
              <span className={warningCount > 0 ? 'font-semibold text-amber-800' : 'text-slate-600'}>
                {warningCount} Warning{warningCount === 1 ? '' : 's'}
              </span>
              <span className="text-slate-300">|</span>
              <span
                className={`font-semibold ${
                  status === 'READY_FOR_APPROVAL' && errorCount === 0 && warningCount === 0
                    ? 'text-emerald-700'
                    : 'text-slate-600'
                }`}
              >
                {status === 'APPROVED'
                  ? 'Approved'
                  : status === 'READY_FOR_APPROVAL' && errorCount === 0 && warningCount === 0
                  ? 'Eligible'
                  : 'Not eligible'}
              </span>
            </div>
          )}

          <button
            type="button"
            onClick={() => setAuditOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <History className="h-3.5 w-3.5" aria-hidden="true" />
            Audit History
          </button>
        </div>
      </div>

      {/* Special State Banners */}
      {status === 'APPROVED' && (
        <div className="flex items-start gap-3 rounded-xl border border-emerald-300 bg-emerald-50 px-4 py-3 text-sm text-emerald-900">
          <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-emerald-700" aria-hidden="true" />
          <div>
            <p className="font-semibold">Invoice Approved (Read-only)</p>
            <p className="text-xs text-emerald-800">
              {invoice.approvedAt
                ? `Approved on ${formatDateTime(invoice.approvedAt)}. `
                : ''}
              This record is locked and records a clerk review decision only (no payment was initiated).
            </p>
          </div>
        </div>
      )}

      {status === 'REJECTED' && (
        <div className="flex items-start gap-3 rounded-xl border border-red-300 bg-red-50 px-4 py-3 text-sm text-red-900">
          <XCircle className="mt-0.5 h-5 w-5 shrink-0 text-red-700" aria-hidden="true" />
          <div>
            <p className="font-semibold">Invoice Rejected (Read-only)</p>
            <p className="text-xs text-red-800">
              {rejectionReason
                ? `Reason: ${rejectionReason}`
                : 'View Audit History for the recorded rejection reason.'}
            </p>
          </div>
        </div>
      )}

      {status === 'DUPLICATE' && (
        <div className="flex flex-col gap-3 rounded-xl border border-red-300 bg-red-50 p-4 text-sm text-red-900 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-start gap-3">
            <Copy className="mt-0.5 h-5 w-5 shrink-0 text-red-700" aria-hidden="true" />
            <div>
              <p className="font-semibold">Duplicate Invoice Detected</p>
              <p className="text-xs text-red-800">
                {invoice.message ||
                  'This invoice matches an existing record and cannot be approved.'}
                {invoice.duplicateOfInvoiceId != null
                  ? ` Original invoice ID: #${invoice.duplicateOfInvoiceId}.`
                  : ''}
              </p>
            </div>
          </div>
          {invoice.duplicateOfInvoiceId != null && (
            <Link
              to={`/invoices/${invoice.duplicateOfInvoiceId}`}
              className="inline-flex shrink-0 items-center justify-center rounded-lg bg-red-700 px-3.5 py-2 text-xs font-medium text-white hover:bg-red-800"
            >
              View Original Invoice
            </Link>
          )}
        </div>
      )}

      {status === 'EXTRACTION_FAILED' && (
        <div
          role="alert"
          className="relative z-0 flex flex-col gap-3 rounded-xl border border-amber-300 bg-amber-50 p-4 text-sm text-amber-950 sm:flex-row sm:items-center sm:justify-between"
        >
          <div className="flex items-start gap-3">
            <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0 text-amber-700" aria-hidden="true" />
            <div>
              <p className="font-semibold">AI Extraction Failed — Manual Entry Available</p>
              <p className="text-xs text-amber-900">
                {extractionFailureIssue?.message
                  ? `${extractionFailureIssue.message} `
                  : 'The original file is stored safely, but AI extraction could not complete. '}
                Retry AI extraction without re-uploading, or enter invoice details manually below.
              </p>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={() => handleJumpToField('vendorName')}
              className="inline-flex items-center gap-1.5 rounded-lg border border-amber-400 bg-white px-3.5 py-2 text-xs font-medium text-amber-950 hover:bg-amber-100"
            >
              <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
              Enter Details Manually
            </button>
            <button
              type="button"
              onClick={handleRetryExtraction}
              disabled={retrying}
              className="inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-3.5 py-2 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-60"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${retrying ? 'animate-spin' : ''}`} aria-hidden="true" />
              {retrying ? 'Retrying...' : 'Retry Extraction'}
            </button>
          </div>
        </div>
      )}

      {(status === 'PROCESSING' || status === 'UPLOADED') && (
        <div
          role="status"
          aria-live="polite"
          className="relative z-0 flex flex-col gap-3 rounded-xl border border-blue-200 bg-blue-50 px-4 py-3.5 text-sm text-blue-950 sm:flex-row sm:items-center sm:justify-between"
        >
          <div className="flex items-start gap-3">
            <Loader2 className={`mt-0.5 h-5 w-5 shrink-0 text-[#2563EB] ${polling ? 'animate-spin' : ''}`} aria-hidden="true" />
            <div>
              <p className="font-semibold">
                AI is extracting your invoice details. This may take a few minutes.
              </p>
              <p className="mt-0.5 text-xs text-blue-800">
                Elapsed time: <span className="font-semibold tabular-nums">{formatElapsed(elapsedSeconds)}</span>.
                Checking status every 5 seconds — you may navigate away and return later.
              </p>
              {elapsedSeconds >= STALLED_JOB_THRESHOLD_SECONDS && (
                <p className="mt-1 text-xs font-medium text-amber-900">
                  This background job has exceeded the expected runtime and may be stalled.
                </p>
              )}
            </div>
          </div>
          {elapsedSeconds >= STALLED_JOB_THRESHOLD_SECONDS && (
            <button
              type="button"
              onClick={handleRetryExtraction}
              disabled={retrying}
              className="inline-flex shrink-0 items-center gap-1.5 rounded-lg border border-amber-400 bg-white px-3.5 py-2 text-xs font-medium text-amber-950 hover:bg-amber-100 disabled:opacity-60"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${retrying ? 'animate-spin' : ''}`} aria-hidden="true" />
              {retrying ? 'Recovering...' : 'Recover Extraction'}
            </button>
          )}
        </div>
      )}

      {/* Conflict / Action Error Banner (preserves unsaved clerk input!) */}
      {(conflictDetected || actionError) && (
        <div
          role="alert"
          className="flex flex-col gap-3 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-900 sm:flex-row sm:items-center sm:justify-between"
        >
          <div className="flex items-start gap-2.5">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-700" aria-hidden="true" />
            <div>
              <p className="font-semibold">
                {getErrorBannerTitle()}
              </p>
              <p className="text-xs text-red-800">{actionError}</p>
              {conflictDetected && (
                <p className="mt-0.5 text-xs text-red-800">
                  Your unsaved edits are still preserved below. Reload to fetch the latest server version.
                </p>
              )}
            </div>
          </div>
          {conflictDetected && (
            <button
              type="button"
              onClick={loadInvoice}
              className="inline-flex shrink-0 items-center gap-1.5 rounded-lg border border-red-300 bg-white px-3 py-1.5 text-xs font-medium text-red-800 hover:bg-red-100"
            >
              <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
              Reload Latest
            </button>
          )}
        </div>
      )}

      {/* Tablet / Mobile Switcher */}
      <div className="flex rounded-lg border border-slate-200 bg-white p-1 lg:hidden">
        <button
          type="button"
          onClick={() => setMobileTab('document')}
          className={`flex-1 inline-flex items-center justify-center gap-1.5 rounded-md py-2 text-xs font-medium transition-colors ${
            mobileTab === 'document'
              ? 'bg-[#2563EB] text-white'
              : 'text-slate-600 hover:bg-slate-100'
          }`}
        >
          <FileText className="h-3.5 w-3.5" aria-hidden="true" />
          Original Document
        </button>
        <button
          type="button"
          onClick={() => setMobileTab('details')}
          className={`flex-1 inline-flex items-center justify-center gap-1.5 rounded-md py-2 text-xs font-medium transition-colors ${
            mobileTab === 'details'
              ? 'bg-[#2563EB] text-white'
              : 'text-slate-600 hover:bg-slate-100'
          }`}
        >
          <ShieldCheck className="h-3.5 w-3.5" aria-hidden="true" />
          Extracted Details
        </button>
      </div>

      {/* Main Side-by-Side Split: 45% Document Viewer | 55% Extracted Details */}
      <div className="flex flex-col gap-5 lg:flex-row lg:items-start">
        {/* Left Panel: Sticky Document Viewer (~45%) */}
        <div
          className={`lg:sticky lg:top-[5rem] lg:z-10 lg:h-[calc(100vh-11rem)] lg:w-[45%] lg:shrink-0 ${
            mobileTab === 'document' ? 'block' : 'hidden lg:block'
          }`}
        >
          <DocumentViewer
            invoiceId={invoice.id}
            originalFileName={invoice.originalFileName}
          />
        </div>

        {/* Right Panel: Extracted Information, Validation, Line Items, Summary (~55%) */}
        <div
          className={`min-w-0 flex-1 space-y-5 lg:w-[55%] ${
            mobileTab === 'details' ? 'block' : 'hidden lg:block'
          }`}
        >
          {isProcessing ? (
            <div className="space-y-5" aria-busy="true" aria-label="Extracting invoice fields">
              <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
                <div className="mb-4 h-4 w-44 animate-pulse rounded bg-slate-200" />
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  <div className="sm:col-span-2 space-y-2">
                    <div className="h-3 w-24 animate-pulse rounded bg-slate-200" />
                    <div className="h-9 w-full animate-pulse rounded-lg bg-slate-100" />
                  </div>
                  {[1, 2, 3, 4].map((n) => (
                    <div key={n} className="space-y-2">
                      <div className="h-3 w-24 animate-pulse rounded bg-slate-200" />
                      <div className="h-9 w-full animate-pulse rounded-lg bg-slate-100" />
                    </div>
                  ))}
                </div>
              </div>

              <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
                <div className="mb-4 h-4 w-28 animate-pulse rounded bg-slate-200" />
                <div className="space-y-2.5">
                  {[1, 2, 3].map((n) => (
                    <div key={n} className="h-8 w-full animate-pulse rounded bg-slate-100" />
                  ))}
                </div>
              </div>

              <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
                <div className="mb-4 h-4 w-36 animate-pulse rounded bg-slate-200" />
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  {[1, 2, 3, 4].map((n) => (
                    <div key={n} className="space-y-2">
                      <div className="h-3 w-24 animate-pulse rounded bg-slate-200" />
                      <div className="h-9 w-full animate-pulse rounded-lg bg-slate-100" />
                    </div>
                  ))}
                </div>
              </div>
            </div>
          ) : (
            <>
              {/* Grouped Validation Issues (excludes EXTRACTION_FAILED so it is never duplicated) */}
              <ValidationIssuesPanel
                issues={visibleIssues}
                invoiceStatus={status}
                readOnly={isReadOnly}
                onJumpToField={handleJumpToField}
                onAcknowledgeClick={(issue) => setIssueToAck(issue)}
              />

              {/* Extracted Invoice Details Form */}
              <section
                className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
                aria-labelledby="extracted-details-heading"
              >
                <div className="mb-4">
                  <h3 id="extracted-details-heading" className="text-sm font-semibold text-slate-900">
                    Extracted Invoice Details
                  </h3>
                  <p className="text-xs text-slate-500">
                    Compare each field against the original document. Missing values are blank and never auto-filled.
                  </p>
                </div>

                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  <div className="sm:col-span-2">
                    <ValidatedInput
                      id="field-vendorName"
                      label="Vendor Name"
                      value={form.vendorName}
                      onChange={(val) => handleFieldChange('vendorName', val)}
                      placeholder="Missing — enter supplier name"
                      disabled={isReadOnly}
                      isModified={form.vendorName !== originalForm.vendorName}
                      hasValidationRun={Boolean(validationResult)}
                      issues={issuesForField('vendorName')}
                    />
                  </div>

                  <ValidatedInput
                    id="field-invoiceNumber"
                    label="Invoice Number"
                    value={form.invoiceNumber}
                    onChange={(val) => handleFieldChange('invoiceNumber', val)}
                    placeholder="Missing — enter invoice number"
                    disabled={isReadOnly}
                    isModified={form.invoiceNumber !== originalForm.invoiceNumber}
                    hasValidationRun={Boolean(validationResult)}
                    issues={issuesForField('invoiceNumber')}
                  />

                  <ValidatedInput
                    id="field-currency"
                    label="Currency (ISO 4217)"
                    value={form.currency}
                    onChange={(val) => handleFieldChange('currency', val.toUpperCase())}
                    placeholder="e.g., USD, EUR, INR"
                    disabled={isReadOnly}
                    isModified={form.currency !== originalForm.currency}
                    hasValidationRun={Boolean(validationResult)}
                    issues={issuesForField('currency')}
                  />

                  <ValidatedInput
                    id="field-invoiceDate"
                    label="Invoice Date"
                    type="date"
                    value={form.invoiceDate}
                    onChange={(val) => handleFieldChange('invoiceDate', val)}
                    disabled={isReadOnly}
                    isModified={form.invoiceDate !== originalForm.invoiceDate}
                    hasValidationRun={Boolean(validationResult)}
                    issues={issuesForField('invoiceDate')}
                  />

                  <ValidatedInput
                    id="field-dueDate"
                    label="Due Date"
                    type="date"
                    value={form.dueDate}
                    onChange={(val) => handleFieldChange('dueDate', val)}
                    disabled={isReadOnly}
                    isModified={form.dueDate !== originalForm.dueDate}
                    hasValidationRun={Boolean(validationResult)}
                    issues={issuesForField('dueDate')}
                  />
                </div>
              </section>

              {/* Editable Line Items Table */}
              <LineItemsEditor
                items={lineItems}
                currency={form.currency || invoice.currency}
                disabled={isReadOnly}
                issues={visibleIssues}
                onChange={setLineItems}
              />

              {/* Financial Summary Card */}
              <FinancialSummaryCard
                form={form}
                original={originalForm}
                disabled={isReadOnly}
                validationResult={validationResult}
                issuesForField={issuesForField}
                onFieldChange={handleFieldChange}
              />
            </>
          )}
        </div>
      </div>

      {/* Sticky Bottom Action Bar (sits cleanly inside document flow so content never hides underneath) */}
      <div className="sticky bottom-0 z-20 -mx-4 mt-2 border-t border-slate-200 bg-white/95 px-4 py-3 shadow-md backdrop-blur-xs sm:-mx-6 sm:px-6 lg:-mx-7 lg:px-7">
        <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
          <div className="text-xs text-slate-600">
            {approvalDisabledReason && status !== 'APPROVED' && status !== 'REJECTED' ? (
              <span className="inline-flex items-center gap-1.5">
                <AlertCircle className="h-3.5 w-3.5 shrink-0 text-amber-600" aria-hidden="true" />
                {approvalDisabledReason}
              </span>
            ) : (
              <span>
                {canApprove
                  ? 'All checks passed. Ready for explicit clerk approval.'
                  : 'Review mode'}
              </span>
            )}
          </div>

          <div className="flex flex-wrap items-center justify-end gap-2">
            {isDirty && !isReadOnly && (
              <button
                type="button"
                onClick={handleCancelChanges}
                disabled={isBusy}
                className="rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
              >
                Cancel Changes
              </button>
            )}

            {!isReadOnly && (
              <button
                type="button"
                onClick={handleSaveCorrections}
                disabled={!isDirty || isBusy}
                className="inline-flex items-center gap-1.5 rounded-lg bg-[#2563EB] px-3.5 py-2 text-xs font-medium text-white hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-50"
              >
                <Save className="h-3.5 w-3.5" aria-hidden="true" />
                {saving
                  ? 'Saving...'
                  : status === 'EXTRACTION_FAILED'
                  ? 'Save Manual Entry'
                  : 'Save Corrections'}
              </button>
            )}

            {!isReadOnly && (
              <button
                type="button"
                onClick={handleRevalidate}
                disabled={isBusy || isDirty}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${validating ? 'animate-spin' : ''}`} aria-hidden="true" />
                {validating ? 'Validating...' : 'Revalidate'}
              </button>
            )}

            {status !== 'APPROVED' && status !== 'REJECTED' && status !== 'PROCESSING' && (
              <button
                type="button"
                onClick={() => setRejectModalOpen(true)}
                disabled={isBusy}
                className="inline-flex items-center gap-1.5 rounded-lg border border-red-300 bg-white px-3.5 py-2 text-xs font-medium text-red-700 hover:bg-red-50 disabled:cursor-not-allowed disabled:opacity-50"
              >
                <XCircle className="h-3.5 w-3.5" aria-hidden="true" />
                Reject Invoice
              </button>
            )}

            <button
              type="button"
              onClick={() => setApproveModalOpen(true)}
              disabled={!canApprove}
              title={approvalDisabledReason || 'Approve invoice'}
              className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-4 py-2 text-xs font-medium text-white hover:bg-emerald-700 disabled:cursor-not-allowed disabled:opacity-50"
            >
              <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
              Approve Invoice
            </button>
          </div>
        </div>
      </div>

      {/* Drawers & Modals */}
      <AuditHistoryDrawer
        open={auditOpen}
        invoiceId={invoice.id}
        onClose={() => setAuditOpen(false)}
      />

      <ApproveInvoiceModal
        open={approveModalOpen}
        invoice={{
          ...invoice,
          vendorName: form.vendorName || invoice.vendorName,
          invoiceNumber: form.invoiceNumber || invoice.invoiceNumber,
          totalAmount: form.totalAmount || invoice.totalAmount,
          currency: form.currency || invoice.currency,
        }}
        busy={approving}
        onConfirm={handleApproveConfirm}
        onClose={() => setApproveModalOpen(false)}
      />

      <RejectInvoiceModal
        open={rejectModalOpen}
        busy={rejecting}
        onConfirm={handleRejectConfirm}
        onClose={() => setRejectModalOpen(false)}
      />

      <AcknowledgeWarningModal
        open={Boolean(issueToAck)}
        issue={issueToAck}
        busy={ackingIssue}
        onConfirm={handleAcknowledgeConfirm}
        onClose={() => setIssueToAck(null)}
      />

      <ConfirmDialog
        open={confirmLeaveOpen}
        title="Leave with unsaved changes?"
        description="You have unsaved edits on this invoice. Leaving now will discard your changes."
        confirmLabel="Discard & Leave"
        cancelLabel="Stay Here"
        variant="danger"
        onConfirm={() => {
          setConfirmLeaveOpen(false);
          navigate('/invoices');
        }}
        onCancel={() => setConfirmLeaveOpen(false)}
      />
    </div>
  );
}
