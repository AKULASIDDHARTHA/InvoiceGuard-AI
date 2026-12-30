import { useEffect, useState } from 'react';
import {
  CheckCircle2,
  Clock,
  FileText,
  History,
  Pencil,
  ShieldAlert,
  Sparkles,
  X,
  XCircle,
} from 'lucide-react';
import { getAuditLogs } from '../../services/invoiceService';
import { formatDateTime } from '../../utils/formatters';
import { LoadingSpinner } from '../common/LoadingSpinner';
import { ErrorState } from '../common/ErrorState';

function getActionMeta(action) {
  switch (action) {
    case 'UPLOADED':
    case 'DUPLICATE_UPLOADED':
      return { label: action === 'DUPLICATE_UPLOADED' ? 'Duplicate Uploaded' : 'Invoice Uploaded', icon: FileText, color: 'bg-slate-100 text-slate-700' };
    case 'EXTRACTION_STARTED':
    case 'EXTRACTION_RETRY_STARTED':
      return { label: action === 'EXTRACTION_RETRY_STARTED' ? 'Extraction Retry Started' : 'AI Extraction Started', icon: Sparkles, color: 'bg-blue-100 text-blue-700' };
    case 'EXTRACTION_COMPLETED':
      return { label: 'AI Extraction Completed', icon: Sparkles, color: 'bg-indigo-100 text-indigo-700' };
    case 'EXTRACTION_FAILED':
      return { label: 'AI Extraction Failed', icon: ShieldAlert, color: 'bg-red-100 text-red-700' };
    case 'VALIDATED':
      return { label: 'Validation Completed', icon: CheckCircle2, color: 'bg-blue-100 text-blue-700' };
    case 'MANUAL_ENTRY_SAVED':
      return { label: 'Manual Entry Saved', icon: Pencil, color: 'bg-indigo-100 text-indigo-700' };
    case 'FIELD_UPDATED':
    case 'LINE_ITEM_ADDED':
    case 'LINE_ITEM_UPDATED':
    case 'LINE_ITEM_REMOVED':
      return { label: action.replace(/_/g, ' '), icon: Pencil, color: 'bg-blue-50 text-[#2563EB]' };
    case 'WARNING_ACKNOWLEDGED':
      return { label: 'Warning Acknowledged', icon: CheckCircle2, color: 'bg-amber-100 text-amber-800' };
    case 'APPROVED':
      return { label: 'Invoice Approved', icon: CheckCircle2, color: 'bg-emerald-100 text-emerald-800' };
    case 'REJECTED':
      return { label: 'Invoice Rejected', icon: XCircle, color: 'bg-red-100 text-red-800' };
    default:
      return { label: (action || 'Event').replace(/_/g, ' '), icon: Clock, color: 'bg-slate-100 text-slate-700' };
  }
}

export function AuditHistoryDrawer({ open, invoiceId, onClose }) {
  const [logs, setLogs] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    if (!open) return;
    function handleKeyDown(event) {
      if (event.key === 'Escape') onClose?.();
    }
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [open, onClose]);

  useEffect(() => {
    if (!open || !invoiceId) return;
    let active = true;

    async function load() {
      setLoading(true);
      setError(null);
      try {
        const data = await getAuditLogs(invoiceId);
        if (active) setLogs(Array.isArray(data) ? data : []);
      } catch (err) {
        if (active) setError(err?.message || 'Unable to load audit history.');
      } finally {
        if (active) setLoading(false);
      }
    }

    load();
    return () => {
      active = false;
    };
  }, [open, invoiceId]);

  if (!open) return null;

  return (
    <div className="fixed inset-0 z-50 flex justify-end" role="dialog" aria-modal="true" aria-label="Audit history">
      <div className="fixed inset-0 bg-slate-900/40" onClick={onClose} aria-hidden="true" />
      <aside className="relative z-10 flex h-full w-full max-w-md flex-col bg-white shadow-xl">
        <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4">
          <div className="flex items-center gap-2">
            <History className="h-5 w-5 text-[#2563EB]" aria-hidden="true" />
            <h2 className="text-base font-semibold text-slate-900">Audit History</h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
            aria-label="Close audit history"
          >
            <X className="h-5 w-5" aria-hidden="true" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto px-5 py-4">
          {loading ? (
            <LoadingSpinner label="Loading audit timeline..." fullPage />
          ) : error ? (
            <ErrorState title="Could not load audit logs" message={error} />
          ) : logs.length === 0 ? (
            <p className="py-10 text-center text-sm text-slate-500">
              No audit log entries recorded for this invoice yet.
            </p>
          ) : (
            <ol className="relative space-y-5 border-l-2 border-slate-200 pl-5">
              {logs.map((entry) => {
                const meta = getActionMeta(entry.action);
                const Icon = meta.icon;
                return (
                  <li key={entry.id} className="relative">
                    <span
                      className={`absolute -left-[31px] flex h-6 w-6 items-center justify-center rounded-full ring-4 ring-white ${meta.color}`}
                    >
                      <Icon className="h-3.5 w-3.5" aria-hidden="true" />
                    </span>
                    <div className="rounded-lg border border-slate-200 bg-slate-50/60 p-3">
                      <div className="flex items-start justify-between gap-2">
                        <p className="text-xs font-semibold text-slate-900 capitalize">
                          {meta.label}
                        </p>
                        <time className="shrink-0 text-[11px] text-slate-500">
                          {formatDateTime(entry.createdAt)}
                        </time>
                      </div>
                      {entry.fieldName && (
                        <p className="mt-1 text-[11px] font-medium text-slate-600">
                          Field: <span className="font-mono">{entry.fieldName}</span>
                        </p>
                      )}
                      {(entry.oldValue != null || entry.newValue != null) && (
                        <div className="mt-1.5 space-y-0.5 text-xs text-slate-700 break-words">
                          {entry.oldValue != null && (
                            <p>
                              <span className="text-slate-500">From:</span> {entry.oldValue}
                            </p>
                          )}
                          {entry.newValue != null && (
                            <p>
                              <span className="text-slate-500">To:</span> {entry.newValue}
                            </p>
                          )}
                        </div>
                      )}
                      {entry.performedBy && (
                        <p className="mt-1.5 text-[11px] text-slate-500">
                          Actor: {entry.performedBy}
                        </p>
                      )}
                    </div>
                  </li>
                );
              })}
            </ol>
          )}
        </div>
      </aside>
    </div>
  );
}
