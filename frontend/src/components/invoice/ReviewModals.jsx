import { useEffect, useState } from 'react';
import { CheckCircle2, Info, X, XCircle } from 'lucide-react';
import { formatCurrency } from '../../utils/formatters';

function ModalShell({ open, title, onClose, busy, children }) {
  useEffect(() => {
    if (!open) return;
    function handleKeyDown(event) {
      if (event.key === 'Escape' && !busy) onClose?.();
    }
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [open, busy, onClose]);

  if (!open) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4" role="dialog" aria-modal="true">
      <div className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-xl">
        <div className="flex items-start justify-between gap-4">
          <h2 className="text-base font-semibold text-slate-900">{title}</h2>
          <button
            type="button"
            onClick={onClose}
            disabled={busy}
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
            aria-label="Close modal"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
        <div className="mt-4">{children}</div>
      </div>
    </div>
  );
}

export function ApproveInvoiceModal({ open, invoice, busy, onConfirm, onClose }) {
  return (
    <ModalShell open={open} title="Confirm Invoice Approval" onClose={onClose} busy={busy}>
      <p className="text-sm text-slate-600">
        Please verify the summary below before recording your approval decision.
      </p>

      <dl className="mt-4 grid grid-cols-2 gap-3 rounded-lg border border-slate-200 bg-slate-50 p-4 text-sm">
        <div>
          <dt className="text-xs text-slate-500">Vendor Name</dt>
          <dd className="font-medium text-slate-900">{invoice?.vendorName || '—'}</dd>
        </div>
        <div>
          <dt className="text-xs text-slate-500">Invoice Number</dt>
          <dd className="font-medium text-slate-900">{invoice?.invoiceNumber || '—'}</dd>
        </div>
        <div>
          <dt className="text-xs text-slate-500">Total Amount</dt>
          <dd className="font-semibold text-slate-900 tabular-nums">
            {formatCurrency(invoice?.totalAmount, invoice?.currency)}
          </dd>
        </div>
        <div>
          <dt className="text-xs text-slate-500">Currency</dt>
          <dd className="font-medium text-slate-900">{invoice?.currency || '—'}</dd>
        </div>
      </dl>

      <div className="mt-4 flex items-start gap-2 rounded-lg border border-blue-200 bg-blue-50 px-3 py-2.5 text-xs text-blue-900">
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-blue-700" aria-hidden="true" />
        <p>
          Approving records your review decision in the audit trail. It does <strong>not</strong> initiate or transfer any financial payment.
        </p>
      </div>

      <div className="mt-6 flex items-center justify-end gap-2.5">
        <button
          type="button"
          onClick={onClose}
          disabled={busy}
          className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60"
        >
          Cancel
        </button>
        <button
          type="button"
          onClick={onConfirm}
          disabled={busy}
          className="inline-flex items-center gap-2 rounded-lg bg-emerald-600 px-4 py-2 text-sm font-medium text-white hover:bg-emerald-700 disabled:opacity-60"
        >
          <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
          {busy ? 'Approving...' : 'Confirm Approval'}
        </button>
      </div>
    </ModalShell>
  );
}

export function RejectInvoiceModal({ open, busy, onConfirm, onClose }) {
  const [reason, setReason] = useState('');

  useEffect(() => {
    if (open) setReason('');
  }, [open]);

  const trimmed = reason.trim();

  return (
    <ModalShell open={open} title="Reject Invoice" onClose={onClose} busy={busy}>
      <p className="text-sm text-slate-600">
        Provide a clear reason explaining why this invoice is being rejected. This reason will be permanently recorded in the audit history.
      </p>

      <div className="mt-4">
        <label htmlFor="rejection-reason" className="block text-xs font-medium text-slate-700">
          Rejection Reason <span className="text-red-600">*</span>
        </label>
        <textarea
          id="rejection-reason"
          rows={4}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder="e.g., Incorrect supplier details or mismatched invoice total..."
          disabled={busy}
          className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-red-500"
        />
      </div>

      <div className="mt-6 flex items-center justify-end gap-2.5">
        <button
          type="button"
          onClick={onClose}
          disabled={busy}
          className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60"
        >
          Cancel
        </button>
        <button
          type="button"
          onClick={() => onConfirm(trimmed)}
          disabled={busy || !trimmed}
          className="inline-flex items-center gap-2 rounded-lg bg-red-600 px-4 py-2 text-sm font-medium text-white hover:bg-red-700 disabled:cursor-not-allowed disabled:opacity-50"
        >
          <XCircle className="h-4 w-4" aria-hidden="true" />
          {busy ? 'Rejecting...' : 'Confirm Rejection'}
        </button>
      </div>
    </ModalShell>
  );
}

export function AcknowledgeWarningModal({ open, issue, busy, onConfirm, onClose }) {
  const [reason, setReason] = useState('');

  useEffect(() => {
    if (open) setReason('');
  }, [open]);

  const trimmed = reason.trim();

  return (
    <ModalShell open={open} title="Acknowledge Review Warning" onClose={onClose} busy={busy}>
      {issue && (
        <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
          <p className="font-semibold">{issue.issueCode}</p>
          <p className="mt-1">{issue.message}</p>
        </div>
      )}

      <div className="mt-4">
        <label htmlFor="ack-reason" className="block text-xs font-medium text-slate-700">
          Review Reason <span className="text-red-600">*</span>
        </label>
        <textarea
          id="ack-reason"
          rows={3}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder="Explain how you verified this warning against the original document..."
          disabled={busy}
          className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-[#2563EB]"
        />
      </div>

      <div className="mt-6 flex items-center justify-end gap-2.5">
        <button
          type="button"
          onClick={onClose}
          disabled={busy}
          className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60"
        >
          Cancel
        </button>
        <button
          type="button"
          onClick={() => onConfirm(trimmed)}
          disabled={busy || !trimmed}
          className="rounded-lg bg-[#2563EB] px-4 py-2 text-sm font-medium text-white hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-50"
        >
          {busy ? 'Saving...' : 'Acknowledge Warning'}
        </button>
      </div>
    </ModalShell>
  );
}
