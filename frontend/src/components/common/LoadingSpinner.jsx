import { Loader2 } from 'lucide-react';

export function LoadingSpinner({ label = 'Loading...', fullPage = false }) {
  return (
    <div
      className={`flex flex-col items-center justify-center gap-3 text-slate-600 ${
        fullPage ? 'min-h-[320px]' : 'py-10'
      }`}
      role="status"
      aria-live="polite"
    >
      <Loader2 className="h-6 w-6 animate-spin text-[#2563EB]" aria-hidden="true" />
      <p className="text-sm font-medium">{label}</p>
    </div>
  );
}
