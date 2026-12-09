import { useState } from 'react';
import { Check, ChevronDown, ChevronUp, Copy, Landmark, Smartphone } from 'lucide-react';
import { ParsedBankReceipt } from '../utils/bankReceiptParser';

interface BankReceiptTableProps {
  receipt: ParsedBankReceipt;
}

export function BankReceiptTable({ receipt }: BankReceiptTableProps) {
  const [copiedField, setCopiedField] = useState<string | null>(null);
  const [showFooter, setShowFooter] = useState(false);

  const isMoMo = receipt.provider === 'MOMO';

  const handleCopy = async (key: string, value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedField(key);
      setTimeout(() => setCopiedField((prev) => (prev === key ? null : prev)), 1500);
    } catch {
      // Ignore clipboard failures in restricted contexts
    }
  };

  const rows: Array<{
    key: string;
    labelVi: string;
    labelEn: string;
    value?: string;
    mono?: boolean;
    copyable?: boolean;
    highlight?: 'white' | 'amount';
  }> = [
    {
      key: 'transDateTime',
      labelVi: 'Ngày, giờ giao dịch',
      labelEn: 'Trans. Date, Time',
      value: receipt.transDateTime,
      mono: true,
    },
    {
      key: 'orderNumber',
      labelVi: 'Số lệnh giao dịch',
      labelEn: 'Order Number',
      value: receipt.orderNumber,
      mono: true,
      copyable: true,
    },
    {
      key: 'debitAccount',
      labelVi: 'Tài khoản nguồn',
      labelEn: 'Debit Account',
      value: receipt.debitAccount,
      mono: true,
      copyable: true,
    },
    {
      key: 'remitterName',
      labelVi: 'Tên người chuyển tiền',
      labelEn: "Remitter's Name",
      value: receipt.remitterName,
    },
    {
      key: 'creditAccount',
      labelVi: 'Tài khoản người hưởng',
      labelEn: 'Credit Account',
      value: receipt.creditAccount,
      mono: true,
      copyable: true,
    },
    {
      key: 'beneficiaryName',
      labelVi: 'Tên người hưởng',
      labelEn: 'Beneficiary Name',
      value: receipt.beneficiaryName,
      highlight: 'white',
    },
    {
      key: 'beneficiaryBank',
      labelVi: 'Tên ngân hàng hưởng',
      labelEn: 'Beneficiary Bank Name',
      value: receipt.beneficiaryBank,
    },
    {
      key: 'amountText',
      labelVi: 'Số tiền',
      labelEn: 'Amount',
      value: receipt.amountText,
      mono: true,
      highlight: 'amount',
    },
  ];

  const hasFeeRow = Boolean(
    receipt.chargeCode || receipt.chargeAmount || receipt.netIncome || receipt.vatAmount
  );

  return (
    <div className="rounded-2xl border border-white/[0.08] bg-[#0B0F17] overflow-hidden shadow-inner">
      {/* Top Bank Accent Strip */}
      <div
        className={`h-1 w-full ${
          isMoMo
            ? 'bg-gradient-to-r from-pink-500/80 via-rose-400 to-pink-500/80'
            : 'bg-gradient-to-r from-emerald-500/80 via-emerald-400 to-teal-400/80'
        }`}
      />

      {/* Receipt Header */}
      <div className="px-4 py-3.5 border-b border-white/[0.06] bg-[#0E1420]/90 text-center space-y-1">
        <div className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[10px] font-semibold border border-white/[0.08] bg-white/[0.03] text-slate-300">
          {isMoMo ? (
            <Smartphone className="w-3 h-3 text-pink-400" />
          ) : (
            <Landmark className="w-3 h-3 text-emerald-400" />
          )}
          <span>{isMoMo ? 'Ví điện tử MoMo' : 'Vietcombank Digibank'}</span>
        </div>
        <h4 className="text-sm font-bold text-[#F8FAFC] tracking-tight pt-0.5">
          {receipt.title}
        </h4>
        {receipt.subtitle && (
          <p className="text-[11px] text-[#94A3B8]">{receipt.subtitle}</p>
        )}
      </div>

      {/* 2-Column Structured Email Receipt Table */}
      <div className="divide-y divide-white/[0.06] text-xs">
        {rows.map((row) =>
          row.value ? (
            <div
              key={row.key}
              className="grid grid-cols-12 items-center hover:bg-white/[0.02] transition-colors"
            >
              <div className="col-span-5 px-3.5 py-2.5 border-r border-white/[0.05] bg-white/[0.015]">
                <p className="text-[11px] font-medium text-slate-300 leading-snug">
                  {row.labelVi}
                </p>
                <p className="text-[10px] text-slate-500 leading-tight mt-0.5">
                  {row.labelEn}
                </p>
              </div>
              <div className="col-span-7 px-3.5 py-2.5 flex items-center justify-between gap-2 min-w-0">
                <span
                  className={`truncate ${row.mono ? 'font-mono tabular-nums' : ''} ${
                    row.highlight === 'amount'
                      ? 'font-bold text-emerald-400 text-sm'
                      : row.highlight === 'white'
                        ? 'font-semibold text-[#F8FAFC]'
                        : 'text-slate-200 font-medium'
                  }`}
                  title={row.value}
                >
                  {row.value}
                </span>
                {row.copyable && (
                  <button
                    type="button"
                    onClick={() => handleCopy(row.key, row.value!)}
                    className="p-1 rounded-md text-slate-400 hover:text-white hover:bg-white/[0.06] shrink-0 transition-colors cursor-pointer"
                    title="Sao chép"
                  >
                    {copiedField === row.key ? (
                      <Check className="w-3.5 h-3.5 text-emerald-400" />
                    ) : (
                      <Copy className="w-3.5 h-3.5" />
                    )}
                  </button>
                )}
              </div>
            </div>
          ) : null
        )}

        {/* Split Charge / Fee Row matching VCB e-receipt layout */}
        {hasFeeRow && (
          <div className="grid grid-cols-1 sm:grid-cols-2 divide-y sm:divide-y-0 sm:divide-x divide-white/[0.06]">
            {/* Left: Charge Code */}
            <div className="grid grid-cols-12 items-center">
              <div className="col-span-6 px-3.5 py-2.5 border-r border-white/[0.05] bg-white/[0.015] h-full flex flex-col justify-center">
                <p className="text-[11px] font-medium text-slate-300 leading-snug">Loại phí</p>
                <p className="text-[10px] text-slate-500 leading-tight mt-0.5">Charge Code</p>
              </div>
              <div className="col-span-6 px-3 py-2.5">
                <p className="text-[11px] font-medium text-slate-200 leading-snug">
                  {receipt.chargeCode || 'Người chuyển trả'}
                </p>
                {receipt.chargeCodeSub && (
                  <p className="text-[10px] text-slate-500 leading-tight mt-0.5">
                    {receipt.chargeCodeSub}
                  </p>
                )}
              </div>
            </div>

            {/* Right: Fee Amounts */}
            <div className="grid grid-cols-12 items-center">
              <div className="col-span-6 px-3.5 py-2.5 border-r border-white/[0.05] bg-white/[0.015] space-y-0.5">
                <p className="text-[11px] font-medium text-slate-300 leading-snug">Số tiền phí</p>
                <p className="text-[10px] text-slate-500 leading-tight">Charge Amount</p>
                <p className="text-[10px] text-slate-500 leading-tight">Net income</p>
                <p className="text-[10px] text-slate-500 leading-tight">VAT</p>
              </div>
              <div className="col-span-6 px-3 py-2.5 text-right font-mono tabular-nums text-[11px] text-slate-200 space-y-0.5 flex flex-col justify-end">
                <p className="invisible text-[11px] leading-snug">-</p>
                <p className="leading-tight">{receipt.chargeAmount || '0 VND'}</p>
                <p className="leading-tight">{receipt.netIncome || '0 VND'}</p>
                <p className="leading-tight">{receipt.vatAmount || '0 VND'}</p>
              </div>
            </div>
          </div>
        )}

        {/* Details of Payment */}
        {receipt.detailsOfPayment && (
          <div className="grid grid-cols-12 items-center">
            <div className="col-span-5 px-3.5 py-2.5 border-r border-white/[0.05] bg-white/[0.015]">
              <p className="text-[11px] font-medium text-slate-300 leading-snug">
                Nội dung chuyển tiền
              </p>
              <p className="text-[10px] text-slate-500 leading-tight mt-0.5">
                Details of Payment
              </p>
            </div>
            <div className="col-span-7 px-3.5 py-2.5 text-slate-100 font-medium break-words">
              {receipt.detailsOfPayment}
            </div>
          </div>
        )}

        {/* Optional Running Balance */}
        {receipt.runningBalance && (
          <div className="grid grid-cols-12 items-center">
            <div className="col-span-5 px-3.5 py-2.5 border-r border-white/[0.05] bg-white/[0.015]">
              <p className="text-[11px] font-medium text-slate-300 leading-snug">
                Số dư sau giao dịch
              </p>
              <p className="text-[10px] text-slate-500 leading-tight mt-0.5">
                Running Balance
              </p>
            </div>
            <div className="col-span-7 px-3.5 py-2.5 font-mono tabular-nums text-slate-200 font-semibold">
              {receipt.runningBalance}
            </div>
          </div>
        )}
      </div>

      {/* Collapsible Legal / Raw Footer Disclaimer */}
      {receipt.footerNote && (
        <div className="border-t border-white/[0.06] bg-[#090D14]">
          <button
            type="button"
            onClick={() => setShowFooter((v) => !v)}
            className="w-full px-3.5 py-2 flex items-center justify-between text-[11px] text-slate-400 hover:text-slate-200 transition-colors cursor-pointer"
          >
            <span>Lưu ý &amp; nội dung gốc từ ngân hàng</span>
            {showFooter ? (
              <ChevronUp className="w-3.5 h-3.5" />
            ) : (
              <ChevronDown className="w-3.5 h-3.5" />
            )}
          </button>
          {showFooter && (
            <div className="px-3.5 pb-3 text-[11px] text-slate-500 leading-relaxed whitespace-pre-wrap break-words max-h-40 overflow-y-auto">
              {receipt.footerNote}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
