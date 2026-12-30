/**
 * Exact decimal arithmetic helpers using BigInt scaling so displayed
 * comparison amounts avoid IEEE-754 floating-point artifacts.
 * These are for display hints only — the Spring Boot backend (BigDecimal)
 * remains the authoritative validation engine.
 */

export function parseDecimalInput(value) {
  if (value === null || value === undefined) return null;
  const trimmed = String(value).trim();
  if (trimmed === '') return null;
  if (!/^-?\d+(\.\d+)?$/.test(trimmed)) return null;
  const negative = trimmed.startsWith('-');
  const unsigned = negative ? trimmed.slice(1) : trimmed;
  const [intPart, fracPart = ''] = unsigned.split('.');
  const scale = fracPart.length;
  const digits = BigInt(intPart + fracPart);
  return { value: negative ? -digits : digits, scale };
}

function pow10(exp) {
  return 10n ** BigInt(exp);
}

function formatScaled(value, scale, minFractionDigits = 2) {
  const negative = value < 0n;
  const abs = negative ? -value : value;
  const divisor = pow10(scale);
  const intPart = abs / divisor;
  let fracPart = (abs % divisor).toString().padStart(scale, '0');
  if (fracPart.length < minFractionDigits) {
    fracPart = fracPart.padEnd(minFractionDigits, '0');
  } else if (fracPart.length > minFractionDigits) {
    // Round display string if scale exceeds minFractionDigits only when trailing zeros can be trimmed
    fracPart = fracPart.replace(/0+$/, '').padEnd(minFractionDigits, '0');
  }
  return `${negative ? '-' : ''}${intPart}.${fracPart}`;
}

export function multiplyDecimals(a, b) {
  const pa = parseDecimalInput(a);
  const pb = parseDecimalInput(b);
  if (!pa || !pb) return null;
  return formatScaled(pa.value * pb.value, pa.scale + pb.scale, 2);
}

export function subtractDecimals(a, b) {
  const pa = parseDecimalInput(a);
  const pb = parseDecimalInput(b);
  if (!pa || !pb) return null;
  const maxScale = Math.max(pa.scale, pb.scale);
  const va = pa.value * pow10(maxScale - pa.scale);
  const vb = pb.value * pow10(maxScale - pb.scale);
  return formatScaled(va - vb, maxScale, 2);
}

export function toNullableDecimal(value) {
  if (value === null || value === undefined) return null;
  const trimmed = String(value).trim();
  if (trimmed === '') return null;
  return trimmed;
}

export function decimalValuesEqual(a, b) {
  const pa = parseDecimalInput(a);
  const pb = parseDecimalInput(b);
  if (pa === null && pb === null) return String(a ?? '').trim() === String(b ?? '').trim();
  if (pa === null || pb === null) return false;
  const maxScale = Math.max(pa.scale, pb.scale);
  return pa.value * pow10(maxScale - pa.scale) === pb.value * pow10(maxScale - pb.scale);
}

export function formatInputDecimal(value) {
  if (value === null || value === undefined) return '';
  return String(value);
}
