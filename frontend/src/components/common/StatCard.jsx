export function StatCard({
  title,
  value,
  subtitle = null,
  icon: Icon,
  tone = 'blue',
  onClick = null,
}) {
  const toneClasses = {
    blue: {
      iconBg: 'bg-blue-50 text-[#2563EB]',
      accent: 'text-slate-900',
    },
    amber: {
      iconBg: 'bg-amber-50 text-amber-700',
      accent: 'text-amber-900',
    },
    green: {
      iconBg: 'bg-emerald-50 text-emerald-700',
      accent: 'text-emerald-900',
    },
    red: {
      iconBg: 'bg-red-50 text-red-700',
      accent: 'text-red-900',
    },
  };

  const styles = toneClasses[tone] || toneClasses.blue;
  const Wrapper = onClick ? 'button' : 'div';

  return (
    <Wrapper
      type={onClick ? 'button' : undefined}
      onClick={onClick || undefined}
      className={`w-full rounded-xl border border-slate-200 bg-white p-5 text-left shadow-xs transition-colors ${
        onClick ? 'hover:border-slate-300 hover:bg-slate-50/70 cursor-pointer' : ''
      }`}
    >
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="text-sm font-medium text-slate-600">{title}</p>
          <p className={`mt-2 text-2xl font-semibold tracking-tight ${styles.accent}`}>
            {value}
          </p>
          {subtitle && <p className="mt-1 text-xs text-slate-500">{subtitle}</p>}
        </div>
        {Icon && (
          <div className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-lg ${styles.iconBg}`}>
            <Icon className="h-5 w-5" aria-hidden="true" />
          </div>
        )}
      </div>
    </Wrapper>
  );
}
