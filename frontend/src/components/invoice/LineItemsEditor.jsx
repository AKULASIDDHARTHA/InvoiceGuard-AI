import { AlertCircle, AlertTriangle, Plus, Trash2 } from 'lucide-react';
import {
  decimalValuesEqual,
  multiplyDecimals,
  subtractDecimals,
} from '../../utils/decimalHelpers';

export function LineItemsEditor({
  items,
  currency,
  disabled = false,
  issues = [],
  onChange,
}) {
  function handleFieldChange(index, field, value) {
    const updated = items.map((item, idx) =>
      idx === index ? { ...item, [field]: value } : item
    );
    onChange(updated);
  }

  function handleAddLineItem() {
    onChange([
      ...items,
      {
        _clientKey: `new-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
        id: null,
        description: '',
        quantity: '',
        unitPrice: '',
        totalPrice: '',
      },
    ]);
  }

  function handleRemoveLineItem(index) {
    onChange(items.filter((_, idx) => idx !== index));
  }

  function getRowIssues(position) {
    const prefix = `lineItems[${position}]`;
    return issues.filter(
      (issue) => !issue.resolved && issue.fieldName && issue.fieldName.startsWith(prefix)
    );
  }

  return (
    <section
      id="section-lineItems"
      className="scroll-mt-24 scroll-mb-32 rounded-xl border border-slate-200 bg-white shadow-xs"
      aria-labelledby="line-items-heading"
    >
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 px-5 py-3.5">
        <div>
          <h3 id="line-items-heading" className="text-sm font-semibold text-slate-900">
            Line Items
          </h3>
          <p className="text-xs text-slate-500">
            Review extracted quantities, unit prices, and line totals. Extracted amounts are never overwritten silently.
          </p>
        </div>

        {!disabled && (
          <button
            type="button"
            onClick={handleAddLineItem}
            className="inline-flex items-center gap-1.5 rounded-lg border border-blue-200 bg-blue-50 px-3 py-1.5 text-xs font-medium text-[#2563EB] hover:bg-blue-100"
          >
            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
            Add Line Item
          </button>
        )}
      </div>

      {items.length === 0 ? (
        <div className="px-5 py-8 text-center text-sm text-slate-500">
          No line items recorded.
          {!disabled && ' Click "Add Line Item" to enter one manually.'}
        </div>
      ) : (
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
            <thead className="bg-slate-50 text-[11px] font-semibold tracking-wide text-slate-600 uppercase">
              <tr>
                <th scope="col" className="w-8 px-3 py-2.5 text-center">#</th>
                <th scope="col" className="min-w-[180px] px-3 py-2.5">Description</th>
                <th scope="col" className="w-24 px-3 py-2.5 text-right">Quantity</th>
                <th scope="col" className="w-28 px-3 py-2.5 text-right">
                  Unit Price{currency ? ` (${currency})` : ''}
                </th>
                <th scope="col" className="w-32 px-3 py-2.5 text-right">
                  Line Total{currency ? ` (${currency})` : ''}
                </th>
                {!disabled && (
                  <th scope="col" className="w-12 px-3 py-2.5 text-center">
                    <span className="sr-only">Remove</span>
                  </th>
                )}
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 bg-white">
              {items.map((item, idx) => {
                const position = idx + 1;
                const rowIssues = getRowIssues(position);
                const hasError = rowIssues.some((issue) => issue.severity === 'ERROR');
                const hasWarning = !hasError && rowIssues.some((issue) => issue.severity === 'WARNING');

                const expectedTotal = multiplyDecimals(item.quantity, item.unitPrice);
                const hasMathMismatch =
                  expectedTotal !== null &&
                  item.totalPrice !== '' &&
                  item.totalPrice !== null &&
                  !decimalValuesEqual(expectedTotal, item.totalPrice);
                const diff = hasMathMismatch
                  ? subtractDecimals(item.totalPrice, expectedTotal)
                  : null;

                const rowHighlight =
                  hasError || hasMathMismatch
                    ? 'bg-red-50/40'
                    : hasWarning
                    ? 'bg-amber-50/40'
                    : '';

                return (
                  <tr
                    key={item._clientKey || item.id || `row-${idx}`}
                    className={`align-top ${rowHighlight}`}
                  >
                    <td className="px-3 py-3 text-center text-xs font-medium text-slate-500">
                      {position}
                    </td>

                    <td className="px-3 py-2.5">
                      <input
                        type="text"
                        value={item.description ?? ''}
                        onChange={(e) => handleFieldChange(idx, 'description', e.target.value)}
                        disabled={disabled}
                        placeholder="Item description"
                        aria-label={`Line item ${position} description`}
                        className="w-full rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-900 focus:border-[#2563EB] disabled:bg-slate-100 disabled:text-slate-600"
                      />
                      {rowIssues.length > 0 && (
                        <ul className="mt-1.5 space-y-0.5">
                          {rowIssues.map((issue) => (
                            <li
                              key={issue.id || `${issue.issueCode}-${issue.fieldName}`}
                              className={`flex items-start gap-1 text-xs ${
                                issue.severity === 'ERROR' ? 'text-red-700' : 'text-amber-800'
                              }`}
                            >
                              {issue.severity === 'ERROR' ? (
                                <AlertCircle className="mt-0.5 h-3 w-3 shrink-0" aria-hidden="true" />
                              ) : (
                                <AlertTriangle className="mt-0.5 h-3 w-3 shrink-0" aria-hidden="true" />
                              )}
                              <span>{issue.message}</span>
                            </li>
                          ))}
                        </ul>
                      )}
                    </td>

                    <td className="px-3 py-2.5">
                      <input
                        type="text"
                        inputMode="decimal"
                        value={item.quantity ?? ''}
                        onChange={(e) => handleFieldChange(idx, 'quantity', e.target.value)}
                        disabled={disabled}
                        placeholder="0"
                        aria-label={`Line item ${position} quantity`}
                        className="w-full rounded-md border border-slate-300 bg-white px-2 py-1.5 text-right text-sm text-slate-900 tabular-nums focus:border-[#2563EB] disabled:bg-slate-100 disabled:text-slate-600"
                      />
                    </td>

                    <td className="px-3 py-2.5">
                      <input
                        type="text"
                        inputMode="decimal"
                        value={item.unitPrice ?? ''}
                        onChange={(e) => handleFieldChange(idx, 'unitPrice', e.target.value)}
                        disabled={disabled}
                        placeholder="0.00"
                        aria-label={`Line item ${position} unit price`}
                        className="w-full rounded-md border border-slate-300 bg-white px-2 py-1.5 text-right text-sm text-slate-900 tabular-nums focus:border-[#2563EB] disabled:bg-slate-100 disabled:text-slate-600"
                      />
                    </td>

                    <td className="px-3 py-2.5">
                      <input
                        type="text"
                        inputMode="decimal"
                        value={item.totalPrice ?? ''}
                        onChange={(e) => handleFieldChange(idx, 'totalPrice', e.target.value)}
                        disabled={disabled}
                        placeholder="0.00"
                        aria-label={`Line item ${position} total price`}
                        className={`w-full rounded-md border px-2 py-1.5 text-right text-sm text-slate-900 tabular-nums focus:border-[#2563EB] disabled:bg-slate-100 disabled:text-slate-600 ${
                          hasMathMismatch ? 'border-red-400 bg-red-50' : 'border-slate-300 bg-white'
                        }`}
                      />
                      {hasMathMismatch && (
                        <div className="mt-1 space-y-0.5 text-right text-[11px] leading-tight text-red-700 tabular-nums">
                          <p>Extracted: {item.totalPrice}</p>
                          <p>Calculated: {expectedTotal}</p>
                          {diff && <p className="font-medium">Diff: {diff}</p>}
                        </div>
                      )}
                    </td>

                    {!disabled && (
                      <td className="px-3 py-2.5 text-center">
                        <button
                          type="button"
                          onClick={() => handleRemoveLineItem(idx)}
                          className="rounded-md p-1.5 text-slate-400 hover:bg-red-50 hover:text-red-700"
                          title={`Remove line item ${position}`}
                          aria-label={`Remove line item ${position}`}
                        >
                          <Trash2 className="h-4 w-4" aria-hidden="true" />
                        </button>
                      </td>
                    )}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
