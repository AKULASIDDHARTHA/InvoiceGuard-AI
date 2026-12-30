import { AlertCircle, AlertTriangle, CheckCircle2, Info, ShieldCheck } from 'lucide-react';

// Mirrors backend InvoiceReviewService.NON_DISMISSIBLE_ISSUE_CODES
const NON_DISMISSIBLE_ISSUE_CODES = new Set([
  'MISSING_VENDOR',
  'MISSING_INVOICE_NUMBER',
  'MISSING_INVOICE_DATE',
  'MISSING_TOTAL',
  'INVALID_QUANTITY',
  'LINE_ITEM_MISMATCH',
  'SUBTOTAL_MISMATCH',
  'TOTAL_MISMATCH',
  'CONFIRMED_DUPLICATE',
  'EXTRACTION_FAILED',
]);

export function canAcknowledgeIssue(issue) {
  if (!issue || issue.resolved) return false;
  if (issue.severity === 'ERROR') return false;
  return !NON_DISMISSIBLE_ISSUE_CODES.has(issue.issueCode);
}

export function ValidationIssuesPanel({
  issues = [],
  invoiceStatus = null,
  readOnly = false,
  onJumpToField,
  onAcknowledgeClick,
}) {
  // Never repeat EXTRACTION_FAILED inside the Critical Errors panel (shown once in the dedicated banner),
  // and never display stale extraction failures while a new extraction is PROCESSING/UPLOADED.
  const unresolved = issues.filter(
    (issue) => !issue.resolved && issue.issueCode !== 'EXTRACTION_FAILED'
  );
  const errors = unresolved.filter((issue) => issue.severity === 'ERROR');
  const warnings = unresolved.filter((issue) => issue.severity === 'WARNING');
  const infos = unresolved.filter((issue) => issue.severity === 'INFO');
  const acknowledged = issues.filter((issue) => issue.resolved && issue.acknowledgedAt);

  if (unresolved.length === 0) {
    // Do not display a misleading green "No unresolved validation issues" card when extraction failed
    if (invoiceStatus === 'EXTRACTION_FAILED') {
      return null;
    }
    return (
      <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-4">
        <div className="flex items-start gap-2.5">
          <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-emerald-700" aria-hidden="true" />
          <div>
            <p className="text-sm font-semibold text-emerald-900">
              No unresolved validation issues
            </p>
            <p className="mt-0.5 text-xs text-emerald-800">
              All deterministic checks completed without blocking errors or unacknowledged warnings.
            </p>
          </div>
        </div>
        {acknowledged.length > 0 && (
          <div className="mt-3 border-t border-emerald-200 pt-2.5">
            <p className="text-xs font-medium text-emerald-900">
              Acknowledged warnings ({acknowledged.length}):
            </p>
            <ul className="mt-1 space-y-1 text-xs text-emerald-800">
              {acknowledged.map((issue) => (
                <li key={issue.id} className="flex items-start gap-1.5">
                  <CheckCircle2 className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>
                    <span className="font-medium">{issue.issueCode}</span>
                    {issue.acknowledgementReason ? ` — "${issue.acknowledgementReason}"` : ''}
                  </span>
                </li>
              ))}
            </ul>
          </div>
        )}
      </div>
    );
  }

  function renderGroup(title, groupIssues, style) {
    if (groupIssues.length === 0) return null;
    const Icon = style.icon;

    return (
      <div className={`rounded-xl border p-4 ${style.container}`}>
        <div className="mb-2.5 flex items-center gap-2">
          <Icon className={`h-4 w-4 ${style.iconColor}`} aria-hidden="true" />
          <h4 className={`text-xs font-semibold tracking-wide uppercase ${style.heading}`}>
            {title} ({groupIssues.length})
          </h4>
        </div>

        <ul className="space-y-2">
          {groupIssues.map((issue) => {
            const acknowledgeable = !readOnly && canAcknowledgeIssue(issue);
            return (
              <li
                key={issue.id || `${issue.issueCode}-${issue.fieldName}`}
                className="flex flex-col gap-2 rounded-lg border border-white/80 bg-white p-3 shadow-xs sm:flex-row sm:items-start sm:justify-between"
              >
                <button
                  type="button"
                  onClick={() => onJumpToField?.(issue.fieldName)}
                  className="text-left min-w-0 flex-1 hover:opacity-80"
                >
                  <div className="flex flex-wrap items-center gap-2">
                    <span className={`rounded px-1.5 py-0.5 text-[10px] font-semibold ${style.codeBadge}`}>
                      {issue.issueCode}
                    </span>
                    {issue.fieldName && (
                      <span className="text-[11px] font-medium text-slate-500">
                        {issue.fieldName}
                      </span>
                    )}
                  </div>
                  <p className="mt-1 text-xs text-slate-800">{issue.message}</p>
                </button>

                {acknowledgeable && (
                  <button
                    type="button"
                    onClick={() => onAcknowledgeClick?.(issue)}
                    className="shrink-0 rounded-lg border border-amber-300 bg-amber-50 px-2.5 py-1.5 text-xs font-medium text-amber-900 hover:bg-amber-100"
                  >
                    Acknowledge
                  </button>
                )}
              </li>
            );
          })}
        </ul>
      </div>
    );
  }

  return (
    <div className="space-y-3">
      {renderGroup('Critical Errors', errors, {
        container: 'border-red-200 bg-red-50/70',
        icon: AlertCircle,
        iconColor: 'text-red-700',
        heading: 'text-red-900',
        codeBadge: 'bg-red-100 text-red-800',
      })}
      {renderGroup('Warnings', warnings, {
        container: 'border-amber-200 bg-amber-50/70',
        icon: AlertTriangle,
        iconColor: 'text-amber-700',
        heading: 'text-amber-900',
        codeBadge: 'bg-amber-100 text-amber-900',
      })}
      {renderGroup('Information', infos, {
        container: 'border-blue-200 bg-blue-50/70',
        icon: Info,
        iconColor: 'text-blue-700',
        heading: 'text-blue-900',
        codeBadge: 'bg-blue-100 text-blue-800',
      })}
    </div>
  );
}
