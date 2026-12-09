export interface ParsedBankReceipt {
  provider: 'VCB' | 'MOMO' | 'BANK';
  title: string;
  subtitle?: string;
  summaryTitle: string;
  transDateTime?: string;
  orderNumber?: string;
  debitAccount?: string;
  remitterName?: string;
  creditAccount?: string;
  beneficiaryName?: string;
  beneficiaryBank?: string;
  amountText?: string;
  chargeCode?: string;
  chargeCodeSub?: string;
  chargeAmount?: string;
  netIncome?: string;
  vatAmount?: string;
  detailsOfPayment?: string;
  runningBalance?: string;
  footerNote?: string;
}

const VIET_CHAR_MAP: Record<string, string> = {
  à: 'a', á: 'a', ả: 'a', ã: 'a', ạ: 'a',
  ă: 'a', ằ: 'a', ắ: 'a', ẳ: 'a', ẵ: 'a', ặ: 'a',
  â: 'a', ầ: 'a', ấ: 'a', ẩ: 'a', ẫ: 'a', ậ: 'a',
  đ: 'd',
  è: 'e', é: 'e', ẻ: 'e', ẽ: 'e', ẹ: 'e',
  ê: 'e', ề: 'e', ế: 'e', ể: 'e', ễ: 'e', ệ: 'e',
  ì: 'i', í: 'i', ỉ: 'i', ĩ: 'i', ị: 'i',
  ò: 'o', ó: 'o', ỏ: 'o', õ: 'o', ọ: 'o',
  ô: 'o', ồ: 'o', ố: 'o', ổ: 'o', ỗ: 'o', ộ: 'o',
  ơ: 'o', ờ: 'o', ớ: 'o', ở: 'o', ỡ: 'o', ợ: 'o',
  ù: 'u', ú: 'u', ủ: 'u', ũ: 'u', ụ: 'u',
  ư: 'u', ừ: 'u', ứ: 'u', ử: 'u', ữ: 'u', ự: 'u',
  ỳ: 'y', ý: 'y', ỷ: 'y', ỹ: 'y', ỵ: 'y',
  À: 'A', Á: 'A', Ả: 'A', Ã: 'A', Ạ: 'A',
  Ă: 'A', Ằ: 'A', Ắ: 'A', Ẳ: 'A', Ẵ: 'A', Ặ: 'A',
  Â: 'A', Ầ: 'A', Ấ: 'A', Ẩ: 'A', Ẫ: 'A', Ậ: 'A',
  Đ: 'D',
  È: 'E', É: 'E', Ẻ: 'E', Ẽ: 'E', Ẹ: 'E',
  Ê: 'E', Ề: 'E', Ế: 'E', Ể: 'E', Ễ: 'E', Ệ: 'E',
  Ì: 'I', Í: 'I', Ỉ: 'I', Ĩ: 'I', Ị: 'I',
  Ò: 'O', Ó: 'O', Ỏ: 'O', Õ: 'O', Ọ: 'O',
  Ô: 'O', Ồ: 'O', Ố: 'O', Ổ: 'O', Ỗ: 'O', Ộ: 'O',
  Ơ: 'O', Ờ: 'O', Ớ: 'O', Ở: 'O', Ỡ: 'O', Ợ: 'O',
  Ù: 'U', Ú: 'U', Ủ: 'U', Ũ: 'U', Ụ: 'U',
  Ư: 'U', Ừ: 'U', Ứ: 'U', Ử: 'U', Ữ: 'U', Ự: 'U',
  Ỳ: 'Y', Ý: 'Y', Ỷ: 'Y', Ỹ: 'Y', Ỵ: 'Y',
};

/**
 * Normalizes NFC-composed Vietnamese text to ASCII 1-to-1 character-for-character,
 * preserving string length and indices so slices on original NFC text stay aligned.
 */
function normalizeAsciiSameLength(nfcText: string): string {
  let out = '';
  for (let i = 0; i < nfcText.length; i++) {
    const ch = nfcText[i];
    out += VIET_CHAR_MAP[ch] ?? ch;
  }
  return out;
}

const RECEIPT_BLOCK_MARKER = '\n---RECEIPT---\n';

const BOILERPLATE_CUTOFF_REGEX =
  /(?:Cam\s*on\s*Quy\s*khach|Thank\s*you\s*for\s*banking|Luu\s*y\s*:|This\s*confirmation\s*is\s*not|De\s*dam\s*bao\s*an\s*toan|To\s*ensure\s*safety|Day\s*la\s*email\s*tu\s*dong|This\s*is\s*an\s*automated\s*email)/i;

const FIELD_LABEL_SPECS: Array<{ key: string; regex: RegExp }> = [
  {
    key: 'transDateTime',
    regex: /(?:Ngay\s*,?\s*gio\s*giao\s*dich(?:[\s/()-]{0,6}Trans\.?\s*Date,?\s*Time\s*\)?)?|Trans\.?\s*Date,?\s*Time)/i,
  },
  {
    key: 'orderNumber',
    regex: /(?:So\s*lenh\s*giao\s*dich(?:[\s/()-]{0,6}Order\s*Number\s*\)?)?|Ma\s*giao\s*dich(?:[\s/()-]{0,6}Transaction\s*(?:ID|No|Ref)\s*\)?)?|Order\s*Number)/i,
  },
  {
    key: 'debitAccount',
    regex: /(?:Tai\s*khoan\s*(?:nguoi\s*chuyen|nguon|trich\s*no|chuyen)(?:[\s/()-]{0,6}(?:Debit|Source)\s*Account\s*\)?)?|Debit\s*Account|Source\s*Account)/i,
  },
  {
    key: 'remitterName',
    regex: /(?:Ten\s*nguoi\s*chuyen(?:\s*tien)?(?:[\s/()-]{0,6}Remitter'?s?\s*Name\s*\)?)?|Remitter'?s?\s*Name)/i,
  },
  {
    key: 'creditAccount',
    regex: /(?:Tai\s*khoan\s*(?:nguoi\s*huong|nhan|ghi\s*co)(?:[\s/()-]{0,6}Credit\s*Account\s*\)?)?|Credit\s*Account)/i,
  },
  {
    key: 'beneficiaryName',
    regex: /(?:Ten\s*nguoi\s*huong(?:[\s/()-]{0,6}Beneficiary\s*Name\s*\)?)?|Nguoi\s*nhan(?:[\s/()-]{0,6}Beneficiary(?:\s*Name)?\s*\)?)?|Beneficiary\s*Name)/i,
  },
  {
    key: 'beneficiaryBank',
    regex: /(?:Ten\s*ngan\s*hang\s*huong(?:[\s/()-]{0,6}Beneficiary\s*Bank(?:\s*Name)?\s*\)?)?|Ngan\s*hang\s*huong(?:[\s/()-]{0,6}Beneficiary\s*Bank(?:\s*Name)?\s*\)?)?|Beneficiary\s*Bank(?:\s*Name)?)/i,
  },
  {
    key: 'amountText',
    regex: /(?:So\s*tien(?!\s*phi|\s*bang\s*chu)(?:\s*giao\s*dich|\s*chuyen(?:\s*khoan)?)?(?:[\s/()-]{0,6}(?:Transaction\s*)?Amount\s*\)?)?)/i,
  },
  {
    key: 'chargeCode',
    regex: /(?:Loai\s*phi(?:[\s/()-]{0,6}Charge\s*Code\s*\)?)?|Charge\s*Code)/i,
  },
  {
    key: 'chargeAmountBlock',
    regex: /(?:So\s*tien\s*phi(?:[\s/()-]{0,6}Charge\s*Amount)?(?:\s*Net\s*income)?(?:\s*VAT)?|Charge\s*Amount(?:\s*Net\s*income)?(?:\s*VAT)?)/i,
  },
  {
    key: 'detailsOfPayment',
    regex: /(?:Noi\s*dung(?:\s*(?:chuyen\s*tien|giao\s*dich))?(?:[\s/()-]{0,6}(?:Details\s*of\s*Payment|Details|Remarks|Content|Description)\s*\)?)?|Details\s*of\s*Payment)/i,
  },
];

function stripProviderPrefix(text: string): { prefixProvider?: 'VCB' | 'MOMO'; cleanText: string } {
  const trimmed = text.trim();
  if (/^\[VCB\]\s*/i.test(trimmed)) {
    return { prefixProvider: 'VCB', cleanText: trimmed.replace(/^\[VCB\]\s*/i, '').trim() };
  }
  if (/^\[MOMO\]\s*/i.test(trimmed)) {
    return { prefixProvider: 'MOMO', cleanText: trimmed.replace(/^\[MOMO\]\s*/i, '').trim() };
  }
  return { cleanText: trimmed };
}

function splitChargeCode(raw?: string): { chargeCode?: string; chargeCodeSub?: string } {
  if (!raw) return {};
  const trimmed = raw.trim();
  const match = trimmed.match(/^(.*?)(?:\s*[/\-]\s*|\s+)(Exclude|Include)\s*$/i);
  if (match) {
    const main = prettifyVietnameseTerm(match[1].trim());
    return { chargeCode: main, chargeCodeSub: match[2].trim() };
  }
  return { chargeCode: prettifyVietnameseTerm(trimmed) };
}

function prettifyVietnameseTerm(val: string): string {
  const lower = val.toLowerCase();
  if (lower === 'nguoi chuyen tra') return 'Người chuyển trả';
  if (lower === 'nguoi nhan tra') return 'Người nhận trả';
  return val;
}

function parseFeeTokens(rawBlock?: string): {
  chargeAmount?: string;
  netIncome?: string;
  vatAmount?: string;
} {
  if (!rawBlock) return {};
  const matches = rawBlock.match(/(\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:VND|VNĐ|DONG)/gi) || [];
  return {
    chargeAmount: matches[0]?.replace(/\s+/g, ' '),
    netIncome: matches[1]?.replace(/\s+/g, ' '),
    vatAmount: matches[2]?.replace(/\s+/g, ' '),
  };
}

function buildSummaryTitle(fields: {
  beneficiaryName?: string;
  detailsOfPayment?: string;
  creditAccount?: string;
  fallbackTitle: string;
}): string {
  const ben = fields.beneficiaryName?.trim();
  const details = fields.detailsOfPayment?.trim();
  if (ben && details) {
    if (details.toUpperCase().includes(ben.toUpperCase())) {
      return details;
    }
    return `${ben} · ${details}`;
  }
  if (ben) return ben;
  if (details) return details;
  if (fields.creditAccount) return `Chuyển tới ${fields.creditAccount}`;
  return fields.fallbackTitle;
}

export function parseBankReceipt(rawText: string | undefined | null): ParsedBankReceipt | null {
  if (!rawText || !rawText.trim()) {
    return null;
  }

  // 1. Structured block appended by new backend ingestion
  const markerIdx = rawText.indexOf(RECEIPT_BLOCK_MARKER);
  if (markerIdx !== -1) {
    const headlineRaw = rawText.slice(0, markerIdx);
    const { prefixProvider, cleanText: headline } = stripProviderPrefix(headlineRaw);
    const bodyLines = rawText.slice(markerIdx + RECEIPT_BLOCK_MARKER.length).split(/\r?\n/);
    const kv: Record<string, string> = {};
    for (const line of bodyLines) {
      const colon = line.indexOf(':');
      if (colon > 0) {
        const k = line.slice(0, colon).trim();
        const v = line.slice(colon + 1).trim();
        if (k && v) kv[k] = v;
      }
    }

    const { chargeCode, chargeCodeSub } = splitChargeCode(kv.chargeCode);
    const provider: 'VCB' | 'MOMO' | 'BANK' = prefixProvider || 'VCB';
    const summaryTitle =
      headline ||
      buildSummaryTitle({
        beneficiaryName: kv.beneficiaryName,
        detailsOfPayment: kv.detailsOfPayment,
        creditAccount: kv.creditAccount,
        fallbackTitle: 'Biên lai chuyển tiền qua tài khoản',
      });

    return {
      provider,
      title: 'Biên lai chuyển tiền qua tài khoản',
      subtitle: '(Payment Receipt)',
      summaryTitle,
      transDateTime: kv.transDateTime,
      orderNumber: kv.orderNumber,
      debitAccount: kv.debitAccount,
      remitterName: kv.remitterName,
      creditAccount: kv.creditAccount,
      beneficiaryName: kv.beneficiaryName,
      beneficiaryBank: kv.beneficiaryBank,
      amountText: kv.amountText,
      chargeCode,
      chargeCodeSub,
      chargeAmount: kv.chargeAmount,
      netIncome: kv.netIncome,
      vatAmount: kv.vatAmount,
      detailsOfPayment: kv.detailsOfPayment,
      runningBalance: kv.runningBalance,
    };
  }

  // 2. Flattened or multiline VCB Digibank Payment Receipt text (including already-saved DB records)
  const nfc = rawText.normalize('NFC');
  const ascii = normalizeAsciiSameLength(nfc);
  const upperAscii = ascii.toUpperCase();

  const looksLikeVcbReceipt =
    upperAscii.includes('BIEN LAI CHUYEN TIEN') ||
    upperAscii.includes('PAYMENT RECEIPT') ||
    upperAscii.includes('TAI KHOAN NGUOI HUONG') ||
    upperAscii.includes('BENEFICIARY NAME') ||
    upperAscii.includes('DEBIT ACCOUNT');

  if (looksLikeVcbReceipt) {
    const spans: Array<{ key: string; start: number; end: number }> = [];
    for (const spec of FIELD_LABEL_SPECS) {
      const m = spec.regex.exec(ascii);
      if (m && m.index !== undefined) {
        spans.push({ key: spec.key, start: m.index, end: m.index + m[0].length });
      }
    }

    if (spans.length >= 2) {
      spans.sort((a, b) => a.start - b.start || a.end - b.end);
      const nonOverlapping: typeof spans = [];
      let cursor = 0;
      for (const sp of spans) {
        if (sp.start >= cursor) {
          nonOverlapping.push(sp);
          cursor = sp.end;
        }
      }

      const cutoffMatch = BOILERPLATE_CUTOFF_REGEX.exec(ascii);
      const receiptEnd = cutoffMatch && cutoffMatch.index !== undefined ? cutoffMatch.index : ascii.length;
      const footerNote =
        cutoffMatch && cutoffMatch.index !== undefined
          ? nfc.slice(cutoffMatch.index).trim()
          : undefined;

      const fields: Record<string, string> = {};
      for (let i = 0; i < nonOverlapping.length; i++) {
        const cur = nonOverlapping[i];
        const valStart = cur.end;
        const valEnd = i + 1 < nonOverlapping.length ? nonOverlapping[i + 1].start : receiptEnd;
        if (valEnd <= valStart) continue;
        const val = nfc
          .slice(valStart, valEnd)
          .replace(/^[\s:/-]+/, '')
          .replace(/\s+/g, ' ')
          .trim();
        if (val) {
          fields[cur.key] = val;
        }
      }

      const { chargeCode, chargeCodeSub } = splitChargeCode(fields.chargeCode);
      const fees = parseFeeTokens(fields.chargeAmountBlock);

      return {
        provider: 'VCB',
        title: 'Biên lai chuyển tiền qua tài khoản',
        subtitle: '(Payment Receipt)',
        summaryTitle: buildSummaryTitle({
          beneficiaryName: fields.beneficiaryName,
          detailsOfPayment: fields.detailsOfPayment,
          creditAccount: fields.creditAccount,
          fallbackTitle: 'Biên lai chuyển tiền qua tài khoản',
        }),
        transDateTime: fields.transDateTime,
        orderNumber: fields.orderNumber,
        debitAccount: fields.debitAccount,
        remitterName: fields.remitterName,
        creditAccount: fields.creditAccount,
        beneficiaryName: fields.beneficiaryName,
        beneficiaryBank: fields.beneficiaryBank,
        amountText: fields.amountText,
        chargeCode,
        chargeCodeSub,
        chargeAmount: fees.chargeAmount,
        netIncome: fees.netIncome,
        vatAmount: fees.vatAmount,
        detailsOfPayment: fields.detailsOfPayment,
        footerNote,
      };
    }
  }

  // 3. MoMo or VCB OTT short alert fallback (only if at least 2 receipt signals appear)
  const { prefixProvider, cleanText } = stripProviderPrefix(rawText);
  const maGdMatch = ascii.match(/(?:Ma\s*GD|TransID)\s*[:#]?\s*([A-Za-z0-9._-]{4,24})/i);
  const soDuMatch = ascii.match(/(?:So\s*du(?:\s*vi)?)\s*[:.]?\s*(\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:VND|VNĐ|DONG|đ|d)/i);
  const noiDungMatch = nfc.match(/(?:Nội\s*dung|Noi\s*dung|Lời\s*nhắn|Loi\s*nhan)\s*[:\-]\s*([^\r\n.]+)/i);

  const hitCount = (maGdMatch ? 1 : 0) + (soDuMatch ? 1 : 0) + (noiDungMatch ? 1 : 0);
  if (hitCount >= 2 || (prefixProvider && (maGdMatch || soDuMatch))) {
    const provider: 'VCB' | 'MOMO' | 'BANK' =
      prefixProvider || (upperAscii.includes('MOMO') ? 'MOMO' : upperAscii.includes('VCB') ? 'VCB' : 'BANK');
    return {
      provider,
      title: provider === 'MOMO' ? 'Biên lai giao dịch MoMo' : 'Thông báo biến động số dư',
      summaryTitle: noiDungMatch?.[1]?.trim() || cleanText,
      orderNumber: maGdMatch?.[1]?.trim(),
      runningBalance: soDuMatch ? `${soDuMatch[1]} VND` : undefined,
      detailsOfPayment: noiDungMatch?.[1]?.trim() || cleanText,
    };
  }

  return null;
}

export function getCleanTransactionTitle(
  description: string | undefined | null,
  fallback?: string
): string {
  const defaultTitle = fallback !== undefined ? fallback : 'Giao dịch';
  if (!description || !description.trim()) {
    return defaultTitle;
  }
  const markerIdx = description.indexOf(RECEIPT_BLOCK_MARKER);
  if (markerIdx !== -1) {
    const headline = stripProviderPrefix(description.slice(0, markerIdx)).cleanText;
    return headline || defaultTitle;
  }

  const parsed = parseBankReceipt(description);
  if (parsed?.summaryTitle) {
    return parsed.summaryTitle;
  }

  const { cleanText } = stripProviderPrefix(description);
  return cleanText || defaultTitle;
}
