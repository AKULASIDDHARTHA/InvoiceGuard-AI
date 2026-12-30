import { AlertCircle } from 'lucide-react';
import { ValidatedInput } from './ValidatedInput';
import { formatCurrency } from '../../utils/formatters';
import { decimalValuesEqual, subtractDecimals } from '../../utils/decimalHelpers';

export function FinancialSummaryCard({
  form,
  original,
  disabled = false,
  validationResult = null,
  issuesForField,
  onFieldChange,
}) {
  const currency = form.currency || original?.currency || '';
  const hasValidationRun = Boolean(validationResult);

  const calcSubtotal = validationResult?.calculatedSubtotal ?? null;
  const calcGrandTotal = validationResult?.calculatedGrandTotal ?? null;

  const subtotalMismatch =
    calcSubtotal !== null &&
    form.subtotal !== '' &&
    !decimalValuesEqual(calcSubtotal, form.subtotal);
  const subtotalDiff = subtotalMismatch ? subtractDecimals(form.subtotal, calcSubtotal) : null;

  const totalMismatch =
    calcGrandTotal !== null &&
    form.totalAmount !== '' &&
    !decimalValuesEqual(calcGrandTotal, form.totalAmount);
  const totalDiff = totalMismatch ? subtractDecimals(form.totalAmount, calcGrandTotal) : null;

  function comparisonHint(label, extractedVal, calculatedVal, diffVal, isMismatch) {
    if (calculatedVal === null) return null;
    if (!isMismatch) {
      return (
        <span className="text-slate-500">
          Calculated {label}: {formatCurrency(calculatedVal, currency)}
        </span>
      );
    }
    return (
      <div className="mt-1 flex items-start gap-1.5 rounded-md border border-red-200 bg-red-50 px-2.5 py-1.5 text-[11px] text-red-800 tabular-nums">
        <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-red-600" aria-hidden="true" />
        <div className="space-y-0.5">
          <p>Extracted: <span className="font-medium">{formatCurrency(extractedVal, currency)}</span></p>
          <p>Calculated: <span className="font-medium">{formatCurrency(calculatedVal, currency)}</span></p>
          <p className="font-semibold">Difference: {diffVal}</p>
        </div>
      </div>
    );
  }

  return (
    <section
      className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
      aria-labelledby="financial-summary-heading"
    >
      <div className="mb-4 flex items-center justify-between gap-2">
        <div>
          <h3 id="financial-summary-heading" className="text-sm font-semibold text-slate-900">
            Financial Summary
          </h3>
          <p className="text-xs text-slate-500">
            Missing amounts are left blank — never converted to zero automatically.
          </p>
        </div>
        {currency && (
          <span className="rounded-md border border-slate-200 bg-slate-50 px-2 py-0.5 text-xs font-semibold text-slate-700">
            {currency}
          </span>
        )}
      </div>

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <ValidatedInput
          id="field-subtotal"
          label="Subtotal"
          inputMode="decimal"
          value={form.subtotal}
          onChange={(val) => onFieldChange('subtotal', val)}
          placeholder="Not extracted"
          disabled={disabled}
          isModified={form.subtotal !== original.subtotal}
          hasValidationRun={hasValidationRun}
          issues={issuesForField('subtotal')}
          extraHint={comparisonHint('subtotal', form.subtotal, calcSubtotal, subtotalDiff, subtotalMismatch)}
        />

        <ValidatedInput
          id="field-taxAmount"
          label="Tax Amount"
          inputMode="decimal"
          value={form.taxAmount}
          onChange={(val) => onFieldChange('taxAmount', val)}
          placeholder="Not extracted"
          disabled={disabled}
          isModified={form.taxAmount !== original.taxAmount}
          hasValidationRun={hasValidationRun}
          issues={issuesForField('taxAmount')}
        />

        <ValidatedInput
          id="field-discountAmount"
          label="Discount Amount"
          inputMode="decimal"
          value={form.discountAmount}
          onChange={(val) => onFieldChange('discountAmount', val)}
          placeholder="Not extracted"
          disabled={disabled}
          isModified={form.discountAmount !== original.discountAmount}
          hasValidationRun={hasValidationRun}
          issues={issuesForField('discountAmount')}
        />

        <ValidatedInput
          id="field-totalAmount"
          label="Grand Total"
          inputMode="decimal"
          value={form.totalAmount}
          onChange={(val) => onFieldChange('totalAmount', val)}
          placeholder="Not extracted"
          disabled={disabled}
          isModified={form.totalAmount !== original.totalAmount}
          hasValidationRun={hasValidationRun}
          issues={issuesForField('totalAmount')}
          extraHint={comparisonHint('grand total', form.totalAmount, calcGrandTotal, totalDiff, totalMismatch)}
        />
      </div>
    </section>
  );
}
