import { AlertCircle, AlertTriangle, CheckCircle2, Pencil } from 'lucide-react';

/**
 * Reusable invoice input field with accessible icon+color validation feedback.
 *
 * Never assumes a field is verified unless backend validation actually ran
 * and produced no unresolved issues for this field.
 */
export function ValidatedInput({
  id,
  label,
  type = 'text',
  value,
  onChange,
  placeholder = '',
  step = undefined,
  disabled = false,
  isModified = false,
  hasValidationRun = false,
  issues = [],
  inputMode = undefined,
  extraHint = null,
}) {
  const activeIssues = issues.filter((issue) => !issue.resolved);
  const hasError = activeIssues.some((issue) => issue.severity === 'ERROR');
  const hasWarning = !hasError && activeIssues.some((issue) => issue.severity === 'WARNING');
  const hasValue = value !== null && value !== undefined && String(value).trim() !== '';

  // Only show green verified check when validation ran cleanly on a non-empty, unmodified value
  const isVerified = hasValidationRun && !isModified && !hasError && !hasWarning && hasValue;

  let borderClass = 'border-slate-300 bg-white focus:border-[#2563EB]';
  let statusIcon = null;

  if (hasError) {
    borderClass = 'border-red-400 bg-red-50/40 focus:border-red-600';
    statusIcon = (
      <span className="inline-flex items-center gap-1 text-[11px] font-medium text-red-700">
        <AlertCircle className="h-3.5 w-3.5" aria-hidden="true" />
        Error
      </span>
    );
  } else if (hasWarning) {
    borderClass = 'border-amber-400 bg-amber-50/40 focus:border-amber-600';
    statusIcon = (
      <span className="inline-flex items-center gap-1 text-[11px] font-medium text-amber-800">
        <AlertTriangle className="h-3.5 w-3.5" aria-hidden="true" />
        Needs review
      </span>
    );
  } else if (isModified) {
    borderClass = 'border-blue-400 bg-blue-50/40 focus:border-[#2563EB]';
    statusIcon = (
      <span className="inline-flex items-center gap-1 text-[11px] font-medium text-[#2563EB]">
        <Pencil className="h-3 w-3" aria-hidden="true" />
        Modified
      </span>
    );
  } else if (isVerified) {
    borderClass = 'border-emerald-300 bg-white focus:border-[#2563EB]';
    statusIcon = (
      <span className="inline-flex items-center gap-1 text-[11px] font-medium text-emerald-700">
        <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
        Checked
      </span>
    );
  }

  return (
    <div className="space-y-1">
      <div className="flex items-center justify-between gap-2">
        <label htmlFor={id} className="text-xs font-medium text-slate-700">
          {label}
        </label>
        {statusIcon}
      </div>

      <input
        id={id}
        type={type}
        step={step}
        inputMode={inputMode}
        value={value ?? ''}
        onChange={(event) => onChange(event.target.value)}
        placeholder={placeholder}
        disabled={disabled}
        aria-invalid={hasError ? 'true' : undefined}
        className={`w-full scroll-mt-24 scroll-mb-32 rounded-lg border px-3 py-2 text-sm text-slate-900 placeholder:text-slate-400 transition-colors disabled:cursor-not-allowed disabled:bg-slate-100 disabled:text-slate-600 ${borderClass}`}
      />

      {extraHint && <div className="text-xs text-slate-600">{extraHint}</div>}

      {activeIssues.length > 0 && (
        <ul className="space-y-0.5 pt-0.5">
          {activeIssues.map((issue) => (
            <li
              key={issue.id || `${issue.issueCode}-${issue.fieldName}`}
              className={`flex items-start gap-1.5 text-xs ${
                issue.severity === 'ERROR' ? 'text-red-700' : 'text-amber-800'
              }`}
            >
              {issue.severity === 'ERROR' ? (
                <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              ) : (
                <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              )}
              <span>{issue.message}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
