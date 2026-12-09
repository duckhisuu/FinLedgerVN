import React, { useEffect, useState } from 'react';
import { motion } from 'framer-motion';
import {
  Activity,
  AlertTriangle,
  ArrowDownLeft,
  ArrowLeftRight,
  ArrowUpRight,
  Check,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  ClipboardPaste,
  Copy,
  Eye,
  EyeOff,
  FileSpreadsheet,
  KeyRound,
  Landmark,
  Loader2,
  Mail,
  RefreshCw,
  ShieldCheck,
  Smartphone,
  Sparkles,
  Unlink,
  Upload,
} from 'lucide-react';
import {
  ConnectedSourceTelemetry,
  GmailSyncRunResult,
  GmailSyncStatus,
  QuickImportSummary,
  SyncedEventLog,
  Wallet,
  financeApi,
  getApiOrigin,
  ingestionApi,
} from '../api/client';
import { useAuth } from '../context/AuthContext';
import { AnimatedCurrency } from '../components/ui/AnimatedCurrency';

const formatVndPlain = (val: number) =>
  new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 0 }).format(Math.round(val));

const CHANNEL_LABEL_VI: Record<string, string> = {
  QUICK_PASTE: 'Dán nhanh',
  STATEMENT: 'Sao kê',
  STATEMENT_IMPORT: 'Sao kê',
  MOBILE_PUSH: 'Điện thoại',
  MOBILE_NOTIFICATION: 'Điện thoại',
  EMAIL: 'Gmail',
  WEBHOOK: 'Tự động',
};

function formatChannelBadge(rawChannel: string): string {
  const key = rawChannel.trim().toUpperCase();
  return CHANNEL_LABEL_VI[key] || rawChannel;
}

export function BankConnectionsPage() {
  const { hideBalance, dataVersion, triggerDataRefresh } = useAuth();

  const [sources, setSources] = useState<ConnectedSourceTelemetry[]>([]);
  const [events, setEvents] = useState<SyncedEventLog[]>([]);
  const [wallets, setWallets] = useState<Wallet[]>([]);
  const [gmailStatus, setGmailStatus] = useState<GmailSyncStatus | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);

  // Gmail 1-click states
  const [connectingGmail, setConnectingGmail] = useState(false);
  const [syncingGmail, setSyncingGmail] = useState(false);
  const [disconnectingGmail, setDisconnectingGmail] = useState(false);
  const [gmailBanner, setGmailBanner] = useState<{
    type: 'success' | 'error';
    text: string;
  } | null>(null);
  const [lastSyncRun, setLastSyncRun] = useState<GmailSyncRunResult | null>(null);

  // Connect / Configure Source Modal
  const [modalProvider, setModalProvider] = useState<'VCB' | 'MOMO' | null>(null);
  const [modalIdentifier, setModalIdentifier] = useState('');
  const [modalWalletId, setModalWalletId] = useState<string>('');
  const [modalWalletName, setModalWalletName] = useState('');
  const [modalInitialBalance, setModalInitialBalance] = useState('');
  const [savingSource, setSavingSource] = useState(false);
  const [modalError, setModalError] = useState<string | null>(null);

  // Sync Hub Tabs: PASTE (5s) | STATEMENT (Excel/CSV) | AUTO (Phone 1-time)
  const [syncTab, setSyncTab] = useState<'PASTE' | 'STATEMENT' | 'AUTO'>('PASTE');

  // Quick-Paste states
  const [pasteProvider, setPasteProvider] = useState<'AUTO' | 'VCB' | 'MOMO'>('AUTO');
  const [pasteText, setPasteText] = useState('');
  const [pasteLoading, setPasteLoading] = useState(false);
  const [pasteError, setPasteError] = useState<string | null>(null);
  const [pasteResult, setPasteResult] = useState<QuickImportSummary | null>(null);

  // Statement Import states
  const [stmtProvider, setStmtProvider] = useState<'AUTO' | 'VCB' | 'MOMO'>('AUTO');
  const [stmtFile, setStmtFile] = useState<File | null>(null);
  const [stmtLoading, setStmtLoading] = useState(false);
  const [stmtError, setStmtError] = useState<string | null>(null);
  const [stmtResult, setStmtResult] = useState<QuickImportSummary | null>(null);

  // Auto mobile/email setup + collapsible advanced panel
  const [guideTab, setGuideTab] = useState<'IOS' | 'ANDROID' | 'EMAIL'>('IOS');
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [showToken, setShowToken] = useState(false);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [rotatingToken, setRotatingToken] = useState(false);
  const [tokenError, setTokenError] = useState<string | null>(null);

  const loadAll = async (silent = false) => {
    if (!silent) setLoading(true);
    else setRefreshing(true);
    try {
      const [srcList, walletSummary, eventLogs, gmailRes] = await Promise.all([
        ingestionApi.getSources(),
        financeApi.getWallets(),
        ingestionApi.getSyncedEvents(),
        ingestionApi.getGmailStatus().catch(() => null),
      ]);
      setSources(srcList);
      setWallets(walletSummary.wallets || []);
      setEvents(eventLogs);
      if (gmailRes) {
        setGmailStatus(gmailRes);
      }
    } catch (err) {
      console.error('Failed to load bank connections telemetry:', err);
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  };

  useEffect(() => {
    if (typeof window !== 'undefined') {
      const params = new URLSearchParams(window.location.search);
      const gmailFlag = params.get('gmail');
      const reason = params.get('reason');
      if (gmailFlag === 'connected') {
        setGmailBanner({
          type: 'success',
          text: 'Đã kết nối Gmail thành công! Hệ thống sẽ tự động kiểm tra và ghi nhận biến động số dư VCB & MoMo.',
        });
        window.history.replaceState({}, '', window.location.pathname);
      } else if (gmailFlag === 'error') {
        setGmailBanner({
          type: 'error',
          text: reason
            ? `Không thể kết nối Gmail: ${reason}`
            : 'Quá trình kết nối Gmail chưa hoàn tất. Vui lòng thử lại.',
        });
        window.history.replaceState({}, '', window.location.pathname);
      }
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [dataVersion]);

  const vcbSource = sources.find((s) => s.providerCode === 'VCB') || null;
  const momoSource = sources.find((s) => s.providerCode === 'MOMO') || null;
  const activeBridgeToken =
    vcbSource?.webhookSecretToken ||
    momoSource?.webhookSecretToken ||
    sources[0]?.webhookSecretToken ||
    '';

  const apiBaseOrigin =
    getApiOrigin() ||
    (typeof window !== 'undefined' ? window.location.origin : 'http://localhost:8080');
  const mobileBridgeUrl = `${apiBaseOrigin}/api/v1/webhooks/mobile-bridge`;
  const inboundEmailUrl = `${apiBaseOrigin}/api/v1/webhooks/inbound-email`;

  const copyValue = async (key: string, val: string) => {
    try {
      await navigator.clipboard.writeText(val);
      setCopiedKey(key);
      setTimeout(() => setCopiedKey(null), 1800);
    } catch {
      // Clipboard fallback ignored
    }
  };

  const handleConnectGmail = async () => {
    setConnectingGmail(true);
    setGmailBanner(null);
    try {
      const { authUrl } = await ingestionApi.getGmailAuthUrl();
      window.location.href = authUrl;
    } catch (err: any) {
      setGmailBanner({
        type: 'error',
        text: err.message || 'Chưa thể khởi tạo liên kết Google OAuth.',
      });
      setConnectingGmail(false);
    }
  };

  const handleSyncGmailNow = async () => {
    setSyncingGmail(true);
    setGmailBanner(null);
    try {
      const res = await ingestionApi.syncGmailNow();
      setLastSyncRun(res);
      setGmailBanner({
        type: 'success',
        text: res.message,
      });
      await loadAll(true);
      if (res.processedCount > 0) {
        triggerDataRefresh();
      }
    } catch (err: any) {
      setGmailBanner({
        type: 'error',
        text: err.message || 'Đồng bộ Gmail thất bại. Vui lòng thử lại.',
      });
    } finally {
      setSyncingGmail(false);
    }
  };

  const handleDisconnectGmail = async () => {
    setDisconnectingGmail(true);
    setGmailBanner(null);
    try {
      await ingestionApi.disconnectGmail();
      setLastSyncRun(null);
      setGmailBanner({
        type: 'success',
        text: 'Đã ngắt kết nối Gmail và thu hồi quyền đọc tự động.',
      });
      await loadAll(true);
    } catch (err: any) {
      setGmailBanner({
        type: 'error',
        text: err.message || 'Không thể ngắt kết nối Gmail.',
      });
    } finally {
      setDisconnectingGmail(false);
    }
  };

  const openConnectModal = (provider: 'VCB' | 'MOMO') => {
    const existing = provider === 'VCB' ? vcbSource : momoSource;
    setModalProvider(provider);
    setModalIdentifier(existing?.accountIdentifier || '');
    setModalWalletId(existing?.walletId || '');
    setModalWalletName(
      existing?.walletName || (provider === 'VCB' ? 'Vietcombank' : 'Ví MoMo')
    );
    setModalInitialBalance(
      existing ? String(Math.round(existing.ledgerBalance)) : ''
    );
    setModalError(null);
  };

  const handleSaveSource = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!modalProvider) return;
    setSavingSource(true);
    setModalError(null);
    try {
      const cleanedBal = modalInitialBalance.trim().replace(/[.,\s]/g, '');
      const balNum = cleanedBal ? Number(cleanedBal) : undefined;
      await ingestionApi.connectSource({
        providerCode: modalProvider,
        accountIdentifier: modalIdentifier.trim(),
        walletId: modalWalletId || undefined,
        walletName: modalWalletName.trim() || undefined,
        initialBalance: balNum !== undefined && !Number.isNaN(balNum) ? balNum : undefined,
      });
      setModalProvider(null);
      await loadAll(true);
      triggerDataRefresh();
    } catch (err: any) {
      setModalError(err.message || 'Không thể lưu cấu hình nguồn tiền.');
    } finally {
      setSavingSource(false);
    }
  };

  const handleRotateToken = async () => {
    setRotatingToken(true);
    setTokenError(null);
    try {
      const updated = await ingestionApi.rotateBridgeToken();
      setSources(updated);
      setShowToken(true);
    } catch (err: any) {
      setTokenError(err.message || 'Không thể cấp lại mã kết nối.');
    } finally {
      setRotatingToken(false);
    }
  };

  const handleQuickPaste = async (previewOnly: boolean) => {
    if (!pasteText.trim()) {
      setPasteError('Vui lòng dán ít nhất 1 tin nhắn biến động VCB hoặc MoMo.');
      return;
    }
    setPasteLoading(true);
    setPasteError(null);
    try {
      const summary = await ingestionApi.quickPaste({
        rawText: pasteText,
        providerHint: pasteProvider,
        previewOnly,
        autoCreateSource: true,
      });
      setPasteResult(summary);
      if (!previewOnly && (summary.processedCount > 0 || summary.internalTransferCount > 0)) {
        await loadAll(true);
        triggerDataRefresh();
      }
    } catch (err: any) {
      setPasteError(err.message || 'Không thể phân tích nội dung đã dán.');
    } finally {
      setPasteLoading(false);
    }
  };

  const handleStatementSelect = async (file: File | null) => {
    if (!file) return;
    setStmtFile(file);
    setStmtError(null);
    setStmtResult(null);
    setStmtLoading(true);
    try {
      const preview = await ingestionApi.importStatement(file, {
        providerCode: stmtProvider,
        previewOnly: true,
        autoCreateSource: true,
      });
      setStmtResult(preview);
    } catch (err: any) {
      setStmtError(err.message || 'Không thể đọc file sao kê.');
    } finally {
      setStmtLoading(false);
    }
  };

  const handleStatementCommit = async () => {
    if (!stmtFile) return;
    setStmtLoading(true);
    setStmtError(null);
    try {
      const committed = await ingestionApi.importStatement(stmtFile, {
        providerCode: stmtProvider,
        previewOnly: false,
        autoCreateSource: true,
      });
      setStmtResult(committed);
      await loadAll(true);
      triggerDataRefresh();
    } catch (err: any) {
      setStmtError(err.message || 'Lỗi khi nhập sao kê vào Sổ cái.');
    } finally {
      setStmtLoading(false);
    }
  };

  return (
    <div className="space-y-6 pb-8">
      {/* Header */}
      <motion.div
        initial={{ opacity: 0, y: 12 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.35 }}
        className="flex flex-wrap items-end justify-between gap-4 border-b border-white/[0.06] pb-5"
      >
        <div>
          <div className="inline-flex items-center gap-2 px-2.5 py-1 rounded-full bg-emerald-500/10 border border-emerald-500/20 mb-2.5">
            <span className="w-1.5 h-1.5 rounded-full bg-emerald-400 animate-pulse" />
            <span className="text-[11px] font-medium text-emerald-300">
              Đồng bộ tài khoản • VCB &amp; MoMo
            </span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-[#F8FAFC]">
            Kết nối Ngân hàng &amp; Ví điện tử
          </h1>
          <p className="text-xs sm:text-sm text-[#94A3B8] mt-1 max-w-2xl">
            Kết nối Gmail bằng 1 cú bấm để tự động ghi nhận giao dịch, hoặc dán tin nhắn / tải sao kê Excel ngay lập tức mà không cần cài thêm app trên điện thoại.
          </p>
        </div>

        <button
          type="button"
          onClick={() => loadAll(true)}
          disabled={refreshing}
          className="px-3.5 py-2 rounded-xl bg-white/[0.04] hover:bg-white/[0.08] border border-white/[0.08] text-xs font-medium text-slate-200 flex items-center gap-2 transition-colors cursor-pointer"
        >
          <RefreshCw className={`w-3.5 h-3.5 text-emerald-400 ${refreshing ? 'animate-spin' : ''}`} />
          <span>Làm mới số dư</span>
        </button>
      </motion.div>

      {/* Gmail OAuth Status Banner */}
      {gmailBanner && (
        <div
          className={`p-3.5 rounded-2xl border text-xs sm:text-sm flex items-center justify-between gap-3 ${
            gmailBanner.type === 'success'
              ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-200'
              : 'bg-rose-500/10 border-rose-500/30 text-rose-200'
          }`}
        >
          <div className="flex items-center gap-2.5">
            {gmailBanner.type === 'success' ? (
              <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
            ) : (
              <AlertTriangle className="w-4 h-4 text-rose-400 shrink-0" />
            )}
            <span>{gmailBanner.text}</span>
          </div>
          <button
            type="button"
            onClick={() => setGmailBanner(null)}
            className="text-xs opacity-70 hover:opacity-100 shrink-0 cursor-pointer"
          >
            Đóng
          </button>
        </div>
      )}

      {/* Primary Hero Card: 1-Click Gmail Auto-Sync (Hướng A) */}
      <motion.div
        initial={{ opacity: 0, y: 12 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.35 }}
        className="bento-card p-5 sm:p-6 border border-emerald-500/20 bg-gradient-to-br from-[#0F1722] via-[#0B1019] to-[#0B1315]"
      >
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-5">
          <div className="space-y-2.5 max-w-2xl">
            <div className="flex flex-wrap items-center gap-2.5">
              <div className="w-10 h-10 rounded-2xl bg-emerald-500/15 border border-emerald-500/30 flex items-center justify-center shrink-0">
                <Mail className="w-5 h-5 text-emerald-400" />
              </div>
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-base sm:text-lg font-bold text-[#F8FAFC]">
                    Tự động qua Gmail
                  </h2>
                  <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-semibold bg-emerald-500/15 text-emerald-300 border border-emerald-500/25">
                    <Sparkles className="w-3 h-3" />
                    1 cú bấm · Tự động 100%
                  </span>
                </div>
                <p className="text-xs text-[#94A3B8] mt-0.5">
                  Chỉ đăng nhập Google 1 lần — tự động lọc email thông báo Vietcombank &amp; MoMo định kỳ, tự tạo ví nếu chưa có và không bao giờ ghi trùng.
                </p>
              </div>
            </div>

            {gmailStatus?.connected ? (
              <div className="p-3.5 rounded-xl bg-[#090B10]/85 border border-white/[0.07] space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span
                      className={`w-2 h-2 rounded-full ${
                        gmailStatus.lastSyncStatus === 'REAUTH_REQUIRED'
                          ? 'bg-amber-400'
                          : 'bg-emerald-400 animate-pulse'
                      }`}
                    />
                    <span className="text-xs font-semibold text-white">
                      {gmailStatus.gmailEmail}
                    </span>
                    <span
                      className={`text-[10px] px-2 py-0.5 rounded-full font-medium border ${
                        gmailStatus.lastSyncStatus === 'REAUTH_REQUIRED'
                          ? 'bg-amber-500/15 text-amber-300 border-amber-500/30'
                          : 'bg-emerald-500/10 text-emerald-300 border-emerald-500/25'
                      }`}
                    >
                      {gmailStatus.lastSyncStatus === 'REAUTH_REQUIRED'
                        ? 'Cần cấp lại quyền'
                        : 'Đang đồng bộ tự động'}
                    </span>
                  </div>
                  <span className="font-mono text-[11px] tabular-nums text-slate-400">
                    Đã đồng bộ: {gmailStatus.totalEmailsSynced} email
                  </span>
                </div>

                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] text-slate-400">
                  <span>
                    Kiểm tra gần nhất:{' '}
                    <strong className="text-slate-200 font-mono font-normal">
                      {gmailStatus.lastSyncedAt
                        ? new Date(gmailStatus.lastSyncedAt).toLocaleString('vi-VN')
                        : 'Chưa đồng bộ'}
                    </strong>
                  </span>
                  {(lastSyncRun?.message || gmailStatus.lastSyncMessage) && (
                    <span className="text-emerald-300/90">
                      • {lastSyncRun?.message || gmailStatus.lastSyncMessage}
                    </span>
                  )}
                </div>
              </div>
            ) : (
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5 pt-1">
                <div className="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-xs text-slate-300">
                  <span className="font-mono text-emerald-400 font-semibold mr-1.5">01.</span>
                  Bấm đăng nhập Google
                </div>
                <div className="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-xs text-slate-300">
                  <span className="font-mono text-emerald-400 font-semibold mr-1.5">02.</span>
                  Chỉ đọc thư VCB &amp; MoMo
                </div>
                <div className="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-xs text-slate-300">
                  <span className="font-mono text-emerald-400 font-semibold mr-1.5">03.</span>
                  Tự ghi sổ &amp; khớp số dư
                </div>
              </div>
            )}

            <p className="flex items-center gap-1.5 text-[11px] text-slate-400">
              <ShieldCheck className="w-3.5 h-3.5 text-emerald-400 shrink-0" />
              <span>
                Chỉ xin quyền đọc tối thiểu (<code className="font-mono text-slate-300">gmail.readonly</code>), bỏ qua thư cá nhân &amp; quảng cáo; token được mã hóa AES-256-GCM.
              </span>
            </p>
          </div>

          <div className="flex flex-col sm:flex-row lg:flex-col items-stretch sm:items-center lg:items-end gap-2.5 shrink-0">
            {gmailStatus?.connected ? (
              <>
                {gmailStatus.lastSyncStatus === 'REAUTH_REQUIRED' && (
                  <button
                    type="button"
                    onClick={handleConnectGmail}
                    disabled={connectingGmail}
                    className="px-4 py-2.5 rounded-xl bg-gradient-to-b from-amber-400 to-amber-500 text-slate-950 text-xs font-bold flex items-center justify-center gap-2 cursor-pointer"
                  >
                    {connectingGmail ? (
                      <Loader2 className="w-4 h-4 animate-spin" />
                    ) : (
                      <Mail className="w-4 h-4" />
                    )}
                    <span>Cấp lại quyền Gmail</span>
                  </button>
                )}
                <button
                  type="button"
                  onClick={handleSyncGmailNow}
                  disabled={syncingGmail}
                  className="px-4 py-2.5 rounded-xl bg-gradient-to-b from-emerald-400 to-emerald-600 hover:brightness-110 text-slate-950 text-xs font-bold flex items-center justify-center gap-2 shadow-lg shadow-emerald-500/20 cursor-pointer disabled:opacity-60"
                >
                  <RefreshCw className={`w-4 h-4 ${syncingGmail ? 'animate-spin' : ''}`} />
                  <span>{syncingGmail ? 'Đang quét Gmail...' : 'Đồng bộ ngay'}</span>
                </button>
                <button
                  type="button"
                  onClick={handleDisconnectGmail}
                  disabled={disconnectingGmail}
                  className="px-3.5 py-2 rounded-xl bg-white/[0.04] hover:bg-rose-500/15 border border-white/[0.08] hover:border-rose-500/30 text-xs font-medium text-slate-300 hover:text-rose-200 flex items-center justify-center gap-1.5 cursor-pointer disabled:opacity-60"
                >
                  <Unlink className="w-3.5 h-3.5" />
                  <span>{disconnectingGmail ? 'Đang ngắt...' : 'Ngắt kết nối'}</span>
                </button>
              </>
            ) : gmailStatus?.oauthConfigured ? (
              <button
                type="button"
                onClick={handleConnectGmail}
                disabled={connectingGmail}
                className="px-5 py-3 rounded-xl bg-gradient-to-b from-emerald-400 to-emerald-600 hover:brightness-110 text-slate-950 text-sm font-bold flex items-center justify-center gap-2 shadow-lg shadow-emerald-500/20 cursor-pointer disabled:opacity-60"
              >
                {connectingGmail ? (
                  <Loader2 className="w-4 h-4 animate-spin" />
                ) : (
                  <Mail className="w-4 h-4" />
                )}
                <span>{connectingGmail ? 'Đang chuyển tới Google...' : 'Kết nối Gmail bằng 1 cú bấm'}</span>
              </button>
            ) : (
              <div className="p-3.5 rounded-xl bg-[#090B10]/90 border border-amber-500/25 max-w-xs space-y-2 text-[11px] text-slate-300">
                <p className="font-semibold text-amber-300 flex items-center gap-1.5">
                  <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
                  <span>Chưa cấu hình Google OAuth trên server</span>
                </p>
                <p className="text-slate-400 leading-relaxed">
                  Thêm <code className="font-mono text-slate-200">GOOGLE_CLIENT_ID</code> và{' '}
                  <code className="font-mono text-slate-200">GOOGLE_CLIENT_SECRET</code> vào Railway để bật nút 1 cú bấm.
                </p>
                {gmailStatus?.redirectUri && (
                  <div className="flex items-center justify-between gap-1.5 bg-white/[0.04] px-2 py-1.5 rounded-lg border border-white/[0.06]">
                    <code className="font-mono text-[10px] text-cyan-300 truncate">
                      {gmailStatus.redirectUri}
                    </code>
                    <button
                      type="button"
                      onClick={() => copyValue('oauth-redirect', gmailStatus.redirectUri!)}
                      className="shrink-0 text-slate-300 hover:text-white cursor-pointer"
                      title="Sao chép Redirect URI"
                    >
                      {copiedKey === 'oauth-redirect' ? (
                        <Check className="w-3.5 h-3.5 text-emerald-400" />
                      ) : (
                        <Copy className="w-3.5 h-3.5" />
                      )}
                    </button>
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      </motion.div>

      {/* Row 1: Connected Wallet Telemetry Cards */}
      {loading ? (
        <div className="py-16 flex justify-center">
          <Loader2 className="w-6 h-6 animate-spin text-emerald-400" />
        </div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
          <SourceTelemetryCard
            providerCode="VCB"
            title="Vietcombank Digibank"
            subtitle="Email Alert · Tin nhắn SMS · Sao kê Excel/CSV"
            accent="emerald"
            icon={<Landmark className="w-5 h-5 text-emerald-400" />}
            source={vcbSource}
            hideBalance={hideBalance}
            onConfigure={() => openConnectModal('VCB')}
          />
          <SourceTelemetryCard
            providerCode="MOMO"
            title="Ví điện tử MoMo"
            subtitle="Biên lai Email · Thông báo Ví · Lịch sử giao dịch"
            accent="rose"
            icon={<Smartphone className="w-5 h-5 text-pink-400" />}
            source={momoSource}
            hideBalance={hideBalance}
            onConfigure={() => openConnectModal('MOMO')}
          />
        </div>
      )}

      {/* Row 2: 7-Col Everyday Sync Hub + 5-Col Recent Activity Stream */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        {/* Left 7 cols: Practical 3-Mode Sync Hub */}
        <motion.div
          initial={{ opacity: 0, y: 14 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.4, delay: 0.08 }}
          className="lg:col-span-7 bento-card p-5 sm:p-6 flex flex-col justify-between gap-5"
        >
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2.5">
                <div className="w-9 h-9 rounded-xl bg-emerald-500/10 border border-emerald-500/25 flex items-center justify-center">
                  <Sparkles className="w-4 h-4 text-emerald-400" />
                </div>
                <div>
                  <h2 className="text-sm font-semibold text-[#F8FAFC]">
                    Nhập nhanh bổ sung (không cần cấu hình)
                  </h2>
                  <p className="text-[11px] text-[#94A3B8]">
                    Dán tin nhắn hoặc tải sao kê bất kỳ lúc nào — tự động chống ghi trùng với Gmail
                  </p>
                </div>
              </div>
            </div>

            {/* 3 Pragmatic Mode Tabs */}
            <div className="grid grid-cols-3 gap-1.5 p-1 rounded-2xl bg-[#090B10]/90 border border-white/[0.07]">
              <button
                type="button"
                onClick={() => setSyncTab('PASTE')}
                className={`py-2 px-2 rounded-xl text-xs font-semibold flex flex-col sm:flex-row items-center justify-center gap-1.5 transition-all cursor-pointer ${
                  syncTab === 'PASTE'
                    ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/35'
                    : 'text-slate-400 hover:text-slate-200 border border-transparent'
                }`}
              >
                <ClipboardPaste className="w-3.5 h-3.5 shrink-0" />
                <span>Dán tin nhắn</span>
                <span className="hidden md:inline font-mono text-[9px] px-1.5 py-0.5 rounded bg-emerald-500/15 text-emerald-300">
                  5s
                </span>
              </button>

              <button
                type="button"
                onClick={() => setSyncTab('STATEMENT')}
                className={`py-2 px-2 rounded-xl text-xs font-semibold flex flex-col sm:flex-row items-center justify-center gap-1.5 transition-all cursor-pointer ${
                  syncTab === 'STATEMENT'
                    ? 'bg-cyan-500/15 text-cyan-300 border border-cyan-500/35'
                    : 'text-slate-400 hover:text-slate-200 border border-transparent'
                }`}
              >
                <FileSpreadsheet className="w-3.5 h-3.5 shrink-0" />
                <span>Nhập sao kê</span>
                <span className="hidden md:inline font-mono text-[9px] px-1.5 py-0.5 rounded bg-cyan-500/15 text-cyan-300">
                  Excel/CSV
                </span>
              </button>

              <button
                type="button"
                onClick={() => setSyncTab('AUTO')}
                className={`py-2 px-2 rounded-xl text-xs font-semibold flex flex-col sm:flex-row items-center justify-center gap-1.5 transition-all cursor-pointer ${
                  syncTab === 'AUTO'
                    ? 'bg-white/[0.1] text-white border border-white/[0.15]'
                    : 'text-slate-400 hover:text-slate-200 border border-transparent'
                }`}
              >
                <Smartphone className="w-3.5 h-3.5 shrink-0" />
                <span>Nâng cao (ĐT)</span>
              </button>
            </div>

            {/* TAB 1: QUICK PASTE */}
            {syncTab === 'PASTE' && (
              <div className="space-y-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-xs text-slate-400">Nguồn tin nhắn:</span>
                  <ProviderSelector value={pasteProvider} onChange={setPasteProvider} />
                </div>

                <textarea
                  rows={5}
                  value={pasteText}
                  onChange={(e) => {
                    setPasteText(e.target.value);
                    if (pasteError) setPasteError(null);
                  }}
                  placeholder={
                    'Copy nguyên văn 1 hoặc nhiều tin nhắn biến động số dư từ Vietcombank / MoMo rồi dán vào đây...\nVí dụ: Số dư TK VCB ... thay đổi -55,000 VND ... hoặc Bạn vừa thanh toán 45.000đ cho ...'
                  }
                  className="w-full rounded-xl bg-[#090B10]/90 border border-white/[0.1] px-3.5 py-3 text-xs sm:text-sm text-slate-100 placeholder:text-slate-500 focus:outline-none focus:border-emerald-500/50 leading-relaxed resize-y"
                />

                {pasteError && (
                  <div className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/30 text-xs text-rose-300">
                    {pasteError}
                  </div>
                )}

                <div className="flex flex-wrap items-center justify-between gap-2">
                  <button
                    type="button"
                    onClick={() => handleQuickPaste(true)}
                    disabled={pasteLoading || !pasteText.trim()}
                    className="px-3.5 py-2 rounded-xl bg-white/[0.06] hover:bg-white/[0.12] border border-white/[0.1] text-xs font-semibold text-slate-200 disabled:opacity-40 flex items-center gap-1.5 cursor-pointer"
                  >
                    {pasteLoading && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                    <span>Kiểm tra trước</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => handleQuickPaste(false)}
                    disabled={pasteLoading || !pasteText.trim()}
                    className="px-4 py-2 rounded-xl bg-gradient-to-b from-emerald-400 to-emerald-600 hover:brightness-110 text-slate-950 text-xs font-bold disabled:opacity-40 flex items-center gap-1.5 cursor-pointer"
                  >
                    {pasteLoading && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                    <span>Ghi vào Sổ cái</span>
                  </button>
                </div>

                {pasteResult && <ImportSummaryBox summary={pasteResult} />}
              </div>
            )}

            {/* TAB 2: BANK STATEMENT EXCEL / CSV IMPORT */}
            {syncTab === 'STATEMENT' && (
              <div className="space-y-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-xs text-slate-400">Định dạng nguồn sao kê:</span>
                  <ProviderSelector value={stmtProvider} onChange={setStmtProvider} />
                </div>

                <label className="flex flex-col items-center justify-center border-2 border-dashed border-white/15 hover:border-cyan-400/50 rounded-2xl p-6 cursor-pointer bg-[#090B10]/70 transition-colors text-center">
                  {stmtLoading ? (
                    <div className="flex flex-col items-center gap-2 text-cyan-400">
                      <Loader2 className="w-7 h-7 animate-spin" />
                      <span className="text-xs font-medium">Đang phân tích file sao kê...</span>
                    </div>
                  ) : (
                    <>
                      <div className="w-11 h-11 rounded-full bg-cyan-500/15 text-cyan-400 flex items-center justify-center mb-2">
                        <Upload className="w-5 h-5" />
                      </div>
                      <span className="text-sm font-semibold text-slate-200">
                        {stmtFile ? stmtFile.name : 'Chọn hoặc kéo thả file sao kê (.xlsx / .csv)'}
                      </span>
                      <span className="text-xs text-slate-400 mt-1 max-w-md">
                        Xuất lịch sử giao dịch từ VCB Digibank hoặc MoMo rồi tải lên — hệ thống tự bỏ qua các dòng đã ghi trước đó.
                      </span>
                    </>
                  )}
                  <input
                    type="file"
                    accept=".csv,.xlsx,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    disabled={stmtLoading}
                    onChange={(e) => {
                      const f = e.target.files?.[0] || null;
                      handleStatementSelect(f);
                      e.target.value = '';
                    }}
                    className="hidden"
                  />
                </label>

                {stmtError && (
                  <div className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/30 text-xs text-rose-300">
                    {stmtError}
                  </div>
                )}

                {stmtResult && (
                  <div className="space-y-3">
                    <ImportSummaryBox summary={stmtResult} />
                    {stmtResult.previewOnly && stmtResult.readyCount > 0 && (
                      <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                        <label className="px-3 py-2 rounded-xl bg-white/[0.05] hover:bg-white/[0.1] text-xs font-medium text-slate-300 cursor-pointer">
                          <span>Chọn file khác</span>
                          <input
                            type="file"
                            accept=".csv,.xlsx,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                            disabled={stmtLoading}
                            onChange={(e) => {
                              const f = e.target.files?.[0] || null;
                              handleStatementSelect(f);
                              e.target.value = '';
                            }}
                            className="hidden"
                          />
                        </label>
                        <button
                          type="button"
                          onClick={handleStatementCommit}
                          disabled={stmtLoading}
                          className="px-4 py-2 rounded-xl bg-gradient-to-b from-emerald-400 to-emerald-600 hover:brightness-110 text-slate-950 text-xs font-bold flex items-center gap-1.5 cursor-pointer"
                        >
                          {stmtLoading && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                          <span>Nhập {stmtResult.readyCount} giao dịch vào Sổ cái</span>
                        </button>
                      </div>
                    )}
                  </div>
                )}
              </div>
            )}

            {/* TAB 3: FRIENDLY 3-STEP MOBILE BRIDGE + COLLAPSIBLE ADVANCED PANEL */}
            {syncTab === 'AUTO' && (
              <div className="space-y-4">
                <div className="flex items-center gap-1 p-1 rounded-xl bg-[#090B10]/90 border border-white/[0.07]">
                  {(['IOS', 'ANDROID', 'EMAIL'] as const).map((tab) => (
                    <button
                      key={tab}
                      type="button"
                      onClick={() => setGuideTab(tab)}
                      className={`flex-1 py-1.5 rounded-lg text-[11px] font-semibold transition-all cursor-pointer ${
                        guideTab === tab
                          ? 'bg-white/[0.1] text-white border border-white/[0.1]'
                          : 'text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      {tab === 'IOS' ? 'iPhone (Phím tắt)' : tab === 'ANDROID' ? 'Android' : 'Email Filter (B)'}
                    </button>
                  ))}
                </div>

                <div className="p-4 rounded-xl bg-[#090B10]/80 border border-white/[0.07] space-y-3 text-xs text-slate-300 leading-relaxed">
                  {guideTab === 'IOS' && (
                    <>
                      <StepItem
                        step={1}
                        text={
                          <>
                            Trên iPhone, mở app <strong className="text-white">Phím tắt (Shortcuts)</strong> → chọn tab{' '}
                            <strong className="text-white">Tự động hóa</strong> → bấm dấu <strong className="text-white">+</strong> chọn{' '}
                            <strong className="text-white">Tin nhắn</strong>.
                          </>
                        }
                      />
                      <StepItem
                        step={2}
                        text={
                          <>
                            Ở mục <strong className="text-white">Tin nhắn chứa</strong> điền <strong className="text-emerald-300">VCB</strong> hoặc{' '}
                            <strong className="text-pink-300">MoMo</strong>, chọn <strong className="text-white">Chạy ngay lập tức</strong>.
                          </>
                        }
                      />
                      <StepItem
                        step={3}
                        text={
                          <>
                            Thêm tác vụ gửi về FinLedger bằng <strong className="text-white">Địa chỉ nhận</strong> và{' '}
                            <strong className="text-white">Mã kết nối</strong> ở mục Kỹ thuật bên dưới.
                          </>
                        }
                      />
                    </>
                  )}
                  {guideTab === 'ANDROID' && (
                    <>
                      <StepItem
                        step={1}
                        text={
                          <>
                            Cài ứng dụng <strong className="text-white">MacroDroid</strong> hoặc <strong className="text-white">Notification Forwarder</strong> trên CH Play và cấp quyền đọc thông báo.
                          </>
                        }
                      />
                      <StepItem
                        step={2}
                        text={
                          <>
                            Chọn lọc thông báo từ ứng dụng <strong className="text-emerald-300">VCB Digibank</strong> và{' '}
                            <strong className="text-pink-300">Ví MoMo</strong>.
                          </>
                        }
                      />
                      <StepItem
                        step={3}
                        text={
                          <>
                            Dán <strong className="text-white">Địa chỉ nhận</strong> &amp; <strong className="text-white">Mã kết nối</strong> ở bên dưới để tự động đồng bộ mỗi khi có giao dịch.
                          </>
                        }
                      />
                    </>
                  )}
                  {guideTab === 'EMAIL' && (
                    <>
                      <StepItem
                        step={1}
                        text="Nếu dùng nút Kết nối Gmail ở trên (Hướng A), bạn không cần cài thêm bước nào dưới đây."
                      />
                      <StepItem
                        step={2}
                        text="Với Hướng B (Webhook chuyển tiếp), cấu hình Cloudflare Email Worker / Apps Script POST nội dung thư về Inbound Email Webhook kèm Mã kết nối."
                      />
                      <StepItem
                        step={3}
                        text="Thông báo từ điện thoại và Gmail về cùng 1 giao dịch trong 5 phút sẽ được tự động gộp, không ghi trùng."
                      />
                    </>
                  )}
                </div>

                {/* Simple Secret Code Card */}
                <div className="p-3.5 rounded-xl bg-[#090B10]/85 border border-white/[0.08] flex flex-wrap items-center justify-between gap-2">
                  <div className="min-w-0">
                    <p className="text-[11px] font-medium text-slate-300 flex items-center gap-1.5">
                      <KeyRound className="w-3.5 h-3.5 text-emerald-400" />
                      <span>Mã kết nối bảo mật của bạn</span>
                    </p>
                    <p className="font-mono text-xs text-slate-100 mt-1 truncate">
                      {activeBridgeToken
                        ? showToken
                          ? activeBridgeToken
                          : `${activeBridgeToken.slice(0, 8)}••••••••••••${activeBridgeToken.slice(-4)}`
                        : 'Hãy bấm "+ Kết nối VCB" hoặc "+ Kết nối MOMO" ở trên để nhận mã.'}
                    </p>
                  </div>
                  {activeBridgeToken && (
                    <div className="flex items-center gap-1.5">
                      <button
                        type="button"
                        onClick={() => setShowToken((v) => !v)}
                        className="p-1.5 rounded-lg bg-white/[0.05] hover:bg-white/[0.1] text-slate-300 cursor-pointer"
                        title={showToken ? 'Ẩn mã' : 'Hiện mã'}
                      >
                        {showToken ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                      </button>
                      <button
                        type="button"
                        onClick={() => copyValue('simple-token', activeBridgeToken)}
                        className="px-2.5 py-1.5 rounded-lg bg-emerald-500/15 border border-emerald-500/30 text-emerald-300 text-xs font-semibold flex items-center gap-1 hover:bg-emerald-500/25 cursor-pointer"
                      >
                        {copiedKey === 'simple-token' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                        <span>{copiedKey === 'simple-token' ? 'Đã chép' : 'Sao chép'}</span>
                      </button>
                    </div>
                  )}
                </div>

                {/* Collapsible Technical Details Drawer */}
                <div className="rounded-xl border border-white/[0.07] bg-[#090B10]/50 overflow-hidden">
                  <button
                    type="button"
                    onClick={() => setShowAdvanced((v) => !v)}
                    className="w-full px-3.5 py-2.5 flex items-center justify-between text-xs font-medium text-slate-400 hover:text-slate-200 hover:bg-white/[0.03] transition-colors cursor-pointer"
                  >
                    <span>Cấu hình nâng cao (Dành cho kỹ thuật)</span>
                    {showAdvanced ? <ChevronUp className="w-4 h-4" /> : <ChevronDown className="w-4 h-4" />}
                  </button>

                  {showAdvanced && (
                    <div className="p-3.5 pt-1 space-y-2.5 border-t border-white/[0.06]">
                      <CopyableField
                        label="Mobile Bridge Endpoint (POST JSON: { rawMessage })"
                        value={mobileBridgeUrl}
                        copyKey="mobile-url"
                        copiedKey={copiedKey}
                        onCopy={copyValue}
                      />
                      <CopyableField
                        label="Inbound Email Webhook (POST JSON: { sender, subject, body })"
                        value={inboundEmailUrl}
                        copyKey="email-url"
                        copiedKey={copiedKey}
                        onCopy={copyValue}
                      />
                      <div className="flex items-center justify-between pt-1">
                        <span className="text-[11px] text-slate-400">
                          Header xác thực: <code className="font-mono text-emerald-300">X-Bridge-Token</code>
                        </span>
                        <button
                          type="button"
                          onClick={handleRotateToken}
                          disabled={!activeBridgeToken || rotatingToken}
                          className="text-[11px] px-2.5 py-1 rounded-lg bg-white/[0.05] hover:bg-white/[0.1] text-slate-300 disabled:opacity-40 cursor-pointer"
                        >
                          {rotatingToken ? 'Đang cấp...' : 'Cấp lại mã bảo mật'}
                        </button>
                      </div>
                      {tokenError && <p className="text-[11px] text-rose-400">{tokenError}</p>}
                    </div>
                  )}
                </div>
              </div>
            )}
          </div>

          <div className="flex items-center gap-2 text-[11px] text-slate-400 pt-2 border-t border-white/[0.06]">
            <ShieldCheck className="w-4 h-4 text-emerald-400 shrink-0" />
            <span>Thông tin tài khoản &amp; SĐT trong nội dung gốc được tự động ẩn danh trước khi lưu nhật ký.</span>
          </div>
        </motion.div>

        {/* Right 5 cols: Real Synced Ingestion Audit Stream */}
        <motion.div
          initial={{ opacity: 0, y: 14 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.4, delay: 0.14 }}
          className="lg:col-span-5 bento-card p-5 sm:p-6 flex flex-col gap-4"
        >
          <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-white/[0.06]">
            <div className="flex items-center gap-2.5">
              <div className="w-9 h-9 rounded-xl bg-emerald-500/10 border border-emerald-500/25 flex items-center justify-center">
                <Activity className="w-4 h-4 text-emerald-400" />
              </div>
              <div>
                <h2 className="text-sm font-semibold text-[#F8FAFC]">
                  Nhật ký đồng bộ gần đây
                </h2>
                <p className="text-[11px] text-[#94A3B8]">
                  Các giao dịch đã tự động ghi vào Sổ cái của bạn
                </p>
              </div>
            </div>
            <span className="font-mono text-[10px] px-2.5 py-1 rounded-full bg-white/[0.04] border border-white/[0.08] text-slate-300">
              {events.length} giao dịch
            </span>
          </div>

          {events.length === 0 ? (
            <div className="flex-1 flex flex-col items-center justify-center py-14 px-6 text-center space-y-3 rounded-xl bg-[#090B10]/60 border border-dashed border-white/[0.08]">
              <div className="w-12 h-12 rounded-2xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-center">
                <ArrowLeftRight className="w-5 h-5 text-slate-400" />
              </div>
              <div className="space-y-1 max-w-sm">
                <p className="text-sm font-semibold text-slate-200">
                  Chưa có giao dịch đồng bộ nào
                </p>
                <p className="text-xs text-slate-400 leading-relaxed">
                  Kết nối Gmail ở trên hoặc thử dán 1 tin nhắn biến động số dư — giao dịch sẽ xuất hiện ngay tại đây.
                </p>
              </div>
            </div>
          ) : (
            <div className="space-y-2.5 max-h-[460px] overflow-y-auto pr-1">
              {events.map((ev) => {
                const isTransfer = ev.entryType === 'TRANSFER';
                const isIn = ev.transferDirection === 'IN';
                const sourceChannels = ev.sourcesMerged.split(',').filter(Boolean);

                return (
                  <div
                    key={ev.id}
                    className="p-3.5 rounded-xl bg-[#090B10]/85 border border-white/[0.07] hover:border-white/[0.14] transition-colors flex flex-col sm:flex-row sm:items-center justify-between gap-3"
                  >
                    <div className="flex items-start gap-3 min-w-0">
                      <div
                        className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 border ${
                          isTransfer
                            ? 'bg-cyan-500/10 border-cyan-500/25 text-cyan-400'
                            : isIn
                              ? 'bg-emerald-500/10 border-emerald-500/25 text-emerald-400'
                              : 'bg-rose-500/10 border-rose-500/25 text-rose-400'
                        }`}
                      >
                        {isTransfer ? (
                          <ArrowLeftRight className="w-4 h-4" />
                        ) : isIn ? (
                          <ArrowDownLeft className="w-4 h-4" />
                        ) : (
                          <ArrowUpRight className="w-4 h-4" />
                        )}
                      </div>

                      <div className="min-w-0 space-y-1">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="font-mono text-[10px] font-bold px-1.5 py-0.5 rounded bg-white/[0.06] text-slate-200">
                            {ev.providerCode}
                          </span>
                          <span className="text-xs font-semibold text-slate-100 truncate max-w-[220px]">
                            {ev.description || ev.walletName}
                          </span>
                        </div>
                        <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-slate-400">
                          <span className="font-mono text-[10px]">
                            {new Date(ev.createdAt).toLocaleString('vi-VN')}
                          </span>
                          {ev.extractedReferenceCode && (
                            <span className="font-mono text-[10px] text-cyan-300 bg-cyan-500/10 px-1.5 py-0.5 rounded">
                              Mã: {ev.extractedReferenceCode}
                            </span>
                          )}
                          <div className="flex items-center gap-1">
                            {sourceChannels.map((ch) => (
                              <span
                                key={ch}
                                className="text-[10px] px-1.5 py-0.5 rounded bg-emerald-500/10 text-emerald-300 border border-emerald-500/20"
                              >
                                {formatChannelBadge(ch)}
                              </span>
                            ))}
                          </div>
                        </div>
                      </div>
                    </div>

                    <div className="flex sm:flex-col items-center sm:items-end justify-between shrink-0 gap-1">
                      <div className="flex items-center gap-1.5">
                        <AnimatedCurrency
                          value={isIn ? ev.amount : -ev.amount}
                          showSign={!isTransfer}
                          hideBalance={hideBalance}
                          showCurrencySymbol={false}
                          className={`text-sm font-bold ${
                            isTransfer
                              ? 'text-cyan-300'
                              : isIn
                                ? 'text-emerald-400'
                                : 'text-rose-400'
                          }`}
                        />
                        <span className="font-mono text-[10px] text-slate-500">VND</span>
                      </div>
                      <span className="font-mono text-[9px] text-slate-500">
                        {isTransfer ? 'Chuyển nội bộ' : isIn ? 'Tiền vào' : 'Chi tiêu'}
                      </span>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </motion.div>
      </div>

      {/* Connect / Edit Source Modal */}
      {modalProvider && (
        <div className="fixed inset-0 z-50 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4">
          <div className="w-full max-w-md bento-card p-6 space-y-4 border border-white/[0.12]">
            <div className="flex items-center justify-between">
              <h3 className="text-base font-bold text-white">
                {modalProvider === 'VCB' ? 'Liên kết Tài khoản Vietcombank' : 'Liên kết Ví MoMo'}
              </h3>
              <button
                type="button"
                onClick={() => setModalProvider(null)}
                className="text-slate-400 hover:text-white text-xs cursor-pointer"
              >
                Đóng
              </button>
            </div>

            {modalError && (
              <div className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/30 text-xs text-rose-300">
                {modalError}
              </div>
            )}

            <form onSubmit={handleSaveSource} className="space-y-3.5">
              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">
                  {modalProvider === 'VCB' ? 'Số tài khoản Vietcombank' : 'Số điện thoại Ví MoMo'}
                </label>
                <input
                  type="text"
                  required
                  value={modalIdentifier}
                  onChange={(e) => setModalIdentifier(e.target.value)}
                  placeholder={modalProvider === 'VCB' ? 'Nhập số TK VCB của bạn' : 'Nhập SĐT đăng ký MoMo'}
                  className="w-full bg-[#090B10] border border-white/[0.1] rounded-xl px-3.5 py-2.5 text-sm font-mono text-white focus:outline-none focus:border-emerald-500/50"
                />
              </div>

              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">
                  Ví lưu giao dịch trên FinLedger
                </label>
                <select
                  value={modalWalletId}
                  onChange={(e) => setModalWalletId(e.target.value)}
                  className="w-full bg-[#090B10] border border-white/[0.1] rounded-xl px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500/50"
                >
                  <option value="">+ Tạo ví mới tự động</option>
                  {wallets.map((w) => (
                    <option key={w.id} value={w.id}>
                      {w.name} ({formatVndPlain(w.balance)} VND)
                    </option>
                  ))}
                </select>
              </div>

              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">
                  Tên hiển thị ví
                </label>
                <input
                  type="text"
                  value={modalWalletName}
                  onChange={(e) => setModalWalletName(e.target.value)}
                  className="w-full bg-[#090B10] border border-white/[0.1] rounded-xl px-3.5 py-2.5 text-sm text-white focus:outline-none focus:border-emerald-500/50"
                />
              </div>

              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">
                  Số dư hiện tại trong tài khoản (VND - tùy chọn)
                </label>
                <input
                  type="text"
                  value={modalInitialBalance}
                  onChange={(e) => setModalInitialBalance(e.target.value)}
                  placeholder="Để trống để giữ nguyên số dư ví"
                  className="w-full bg-[#090B10] border border-white/[0.1] rounded-xl px-3.5 py-2.5 text-sm font-mono text-white focus:outline-none focus:border-emerald-500/50"
                />
              </div>

              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setModalProvider(null)}
                  className="px-4 py-2 rounded-xl bg-white/[0.05] text-xs font-medium text-slate-300 hover:bg-white/[0.1] cursor-pointer"
                >
                  Hủy
                </button>
                <button
                  type="submit"
                  disabled={savingSource}
                  className="px-4 py-2 rounded-xl bg-gradient-to-b from-emerald-400 to-emerald-600 text-slate-950 text-xs font-bold flex items-center gap-1.5 cursor-pointer"
                >
                  {savingSource && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                  <span>Lưu liên kết</span>
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}

function ProviderSelector({
  value,
  onChange,
}: {
  value: 'AUTO' | 'VCB' | 'MOMO';
  onChange: (next: 'AUTO' | 'VCB' | 'MOMO') => void;
}) {
  const options: Array<{ id: 'AUTO' | 'VCB' | 'MOMO'; label: string }> = [
    { id: 'AUTO', label: 'Tự nhận diện' },
    { id: 'VCB', label: 'Vietcombank' },
    { id: 'MOMO', label: 'Ví MoMo' },
  ];
  return (
    <div className="inline-flex items-center gap-1 p-1 rounded-xl bg-[#090B10]/90 border border-white/[0.07]">
      {options.map((opt) => (
        <button
          key={opt.id}
          type="button"
          onClick={() => onChange(opt.id)}
          className={`px-2.5 py-1 rounded-lg text-[11px] font-medium transition-colors cursor-pointer ${
            value === opt.id
              ? 'bg-white/[0.12] text-white'
              : 'text-slate-400 hover:text-slate-200'
          }`}
        >
          {opt.label}
        </button>
      ))}
    </div>
  );
}

function ImportSummaryBox({ summary }: { summary: QuickImportSummary }) {
  const visibleItems = summary.items.slice(0, 30);
  return (
    <div className="p-3.5 rounded-xl bg-[#090B10]/85 border border-white/[0.08] space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
          {summary.previewOnly ? (
            <span className="px-2 py-0.5 rounded-full bg-cyan-500/15 text-cyan-300 border border-cyan-500/30 font-medium">
              Nhận diện {summary.readyCount}/{summary.totalRows} giao dịch
            </span>
          ) : (
            <span className="px-2 py-0.5 rounded-full bg-emerald-500/15 text-emerald-300 border border-emerald-500/30 font-medium">
              Đã ghi {summary.processedCount} mới
              {summary.internalTransferCount > 0 ? ` • ${summary.internalTransferCount} chuyển nội bộ` : ''}
              {summary.duplicateCount > 0 ? ` • ${summary.duplicateCount} bỏ qua trùng` : ''}
            </span>
          )}
          {summary.unparsedCount > 0 && (
            <span className="px-2 py-0.5 rounded-full bg-amber-500/15 text-amber-300 border border-amber-500/30">
              {summary.unparsedCount} dòng chưa đọc được
            </span>
          )}
        </div>

        <div className="flex items-center gap-3 text-[11px] font-mono tabular-nums">
          {summary.totalInAmount > 0 && (
            <span className="text-emerald-400">+{formatVndPlain(summary.totalInAmount)} VND</span>
          )}
          {summary.totalOutAmount > 0 && (
            <span className="text-rose-400">-{formatVndPlain(summary.totalOutAmount)} VND</span>
          )}
        </div>
      </div>

      {summary.autoCreatedSources.length > 0 && (
        <p className="text-[11px] text-emerald-300">
          Đã tự động tạo và liên kết ví: {summary.autoCreatedSources.join(', ')}.
        </p>
      )}

      <div className="space-y-1.5 max-h-56 overflow-y-auto pr-1">
        {visibleItems.map((it, idx) => {
          const isOk =
            it.status === 'READY' ||
            it.status === 'PROCESSED' ||
            it.status === 'INTERNAL_TRANSFER_CREATED' ||
            it.status === 'INTERNAL_TRANSFER_LINKED';
          const isDup = it.status === 'MERGED_DUPLICATE';
          const isIn = it.transferDirection === 'IN';

          return (
            <div
              key={idx}
              className="p-2.5 rounded-lg bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2 text-xs"
            >
              <div className="min-w-0 space-y-0.5">
                <div className="flex items-center gap-1.5">
                  {it.providerCode && (
                    <span className="font-mono text-[10px] font-bold px-1.5 py-0.5 rounded bg-white/[0.08] text-slate-200">
                      {it.providerCode}
                    </span>
                  )}
                  {it.linkedBankTransfer && (
                    <span className="text-[10px] px-1.5 py-0.5 rounded bg-cyan-500/15 text-cyan-300 border border-cyan-500/25">
                      Chuyển nội bộ
                    </span>
                  )}
                  <span className="text-slate-100 truncate max-w-[260px]">
                    {it.description || it.rawExcerpt || 'Giao dịch'}
                  </span>
                </div>
                <p
                  className={`text-[11px] ${
                    isDup ? 'text-slate-400' : isOk ? 'text-emerald-400/90' : 'text-amber-300'
                  }`}
                >
                  {it.message}
                  {it.occurredAt ? ` • ${new Date(it.occurredAt).toLocaleDateString('vi-VN')}` : ''}
                </p>
              </div>

              {it.amount !== null && (
                <div className="shrink-0 font-mono tabular-nums text-right">
                  <span className={isIn ? 'text-emerald-400 font-semibold' : 'text-rose-400 font-semibold'}>
                    {isIn ? '+' : '-'}
                    {formatVndPlain(it.amount)}
                  </span>
                  <span className="text-[10px] text-slate-500 ml-1">VND</span>
                </div>
              )}
            </div>
          );
        })}
        {summary.items.length > 30 && (
          <p className="text-center text-[11px] text-slate-500 pt-1">
            Đang hiển thị 30 / {summary.items.length} giao dịch đầu tiên.
          </p>
        )}
      </div>
    </div>
  );
}

function StepItem({ step, text }: { step: number; text: React.ReactNode }) {
  return (
    <div className="flex items-start gap-2.5">
      <span className="w-5 h-5 rounded-full bg-emerald-500/15 border border-emerald-500/30 text-emerald-300 font-mono text-[11px] font-bold flex items-center justify-center shrink-0 mt-0.5">
        {step}
      </span>
      <p className="flex-1">{text}</p>
    </div>
  );
}

function SourceTelemetryCard({
  providerCode,
  title,
  subtitle,
  accent,
  icon,
  source,
  hideBalance,
  onConfigure,
}: {
  providerCode: 'VCB' | 'MOMO';
  title: string;
  subtitle: string;
  accent: 'emerald' | 'rose';
  icon: React.ReactNode;
  source: ConnectedSourceTelemetry | null;
  hideBalance: boolean;
  onConfigure: () => void;
}) {
  const isEmerald = accent === 'emerald';
  const ringBg = isEmerald
    ? 'bg-emerald-500/10 border-emerald-500/25'
    : 'bg-pink-500/10 border-pink-500/25';
  const dotColor = isEmerald ? 'bg-emerald-400' : 'bg-pink-400';

  return (
    <motion.div
      initial={{ opacity: 0, y: 12 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.35 }}
      className="bento-card p-5 sm:p-6 flex flex-col justify-between gap-5"
    >
      <div className="flex items-start justify-between gap-3">
        <div className="flex items-center gap-3.5">
          <div className={`w-11 h-11 rounded-2xl border flex items-center justify-center ${ringBg}`}>
            {icon}
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-base font-bold text-[#F8FAFC]">{title}</h2>
              <span className="font-mono text-[10px] px-1.5 py-0.5 rounded bg-white/[0.06] text-slate-300">
                {providerCode}
              </span>
            </div>
            <p className="text-xs text-[#94A3B8] mt-0.5">{subtitle}</p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          {source ? (
            <span
              className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10px] font-semibold border ${
                isEmerald
                  ? 'bg-emerald-500/10 text-emerald-300 border-emerald-500/25'
                  : 'bg-pink-500/10 text-pink-300 border-pink-500/25'
              }`}
            >
              <span className={`w-1.5 h-1.5 rounded-full animate-pulse ${dotColor}`} />
              ĐANG HOẠT ĐỘNG
            </span>
          ) : (
            <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10px] text-zinc-400 bg-white/[0.04] border border-white/[0.08]">
              CHƯA LIÊN KẾT
            </span>
          )}
        </div>
      </div>

      {source ? (
        <>
          <div className="grid grid-cols-2 gap-3.5 p-3.5 rounded-xl bg-[#090B10]/75 border border-white/[0.06]">
            <div>
              <p className="text-[11px] text-slate-400">Số dư trên FinLedger</p>
              <div className="mt-1 flex items-center gap-1.5">
                <AnimatedCurrency
                  value={source.ledgerBalance}
                  hideBalance={hideBalance}
                  showCurrencySymbol={false}
                  className="text-lg sm:text-xl font-bold text-[#F8FAFC]"
                />
                <span className="font-mono text-[10px] px-1.5 py-0.5 rounded bg-white/[0.06] text-slate-400">
                  VND
                </span>
              </div>
            </div>

            <div>
              <p className="text-[11px] text-slate-400">Số dư ngân hàng báo</p>
              {source.lastReportedBalance !== null ? (
                <div className="mt-1 flex items-center gap-1.5">
                  <AnimatedCurrency
                    value={source.lastReportedBalance}
                    hideBalance={hideBalance}
                    showCurrencySymbol={false}
                    className={`text-lg sm:text-xl font-bold ${isEmerald ? 'text-emerald-400' : 'text-pink-400'}`}
                  />
                  <span className="font-mono text-[10px] px-1.5 py-0.5 rounded bg-white/[0.06] text-slate-400">
                    VND
                  </span>
                </div>
              ) : (
                <p className="mt-2 text-xs text-slate-500">Chưa có biến động</p>
              )}
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
            <div className="flex items-center gap-2 text-xs text-slate-400">
              <span>TK/SĐT:</span>
              <code className="font-mono text-slate-200 bg-white/[0.05] px-2 py-0.5 rounded">
                {source.accountIdentifier}
              </code>
              <span className="text-slate-600">•</span>
              <span className="truncate max-w-[140px] text-slate-300">{source.walletName}</span>
            </div>

            <div className="flex items-center gap-2">
              {source.reconciliationDelta !== null ? (
                source.reconciled ? (
                  <span className="inline-flex items-center gap-1 text-[11px] font-semibold px-2.5 py-1 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/25">
                    <CheckCircle2 className="w-3.5 h-3.5" />
                    Khớp số dư (Δ = 0 VND)
                  </span>
                ) : (
                  <span className="inline-flex items-center gap-1 font-mono text-[11px] font-semibold px-2.5 py-1 rounded-full bg-amber-500/10 text-amber-300 border border-amber-500/25">
                    <AlertTriangle className="w-3.5 h-3.5" />
                    Chênh lệch Δ = {formatVndPlain(source.reconciliationDelta)} VND
                  </span>
                )
              ) : (
                <span className="text-[11px] px-2.5 py-1 rounded-full bg-white/[0.04] text-slate-400 border border-white/[0.06]">
                  Chờ biến động đầu tiên
                </span>
              )}

              <button
                type="button"
                onClick={onConfigure}
                className="px-2.5 py-1 rounded-lg bg-white/[0.05] hover:bg-white/[0.1] text-[11px] font-medium text-slate-200 cursor-pointer"
              >
                Chỉnh sửa
              </button>
            </div>
          </div>
        </>
      ) : (
        <div className="flex items-center justify-between gap-4 p-4 rounded-xl bg-[#090B10]/60 border border-dashed border-white/[0.1]">
          <p className="text-xs text-slate-400">
            Chưa liên kết {providerCode}. Kết nối Gmail, dán tin nhắn hoặc thêm thủ công để tự động tạo ví.
          </p>
          <button
            type="button"
            onClick={onConfigure}
            className="shrink-0 px-3.5 py-2 rounded-xl bg-white/[0.08] hover:bg-white/[0.14] text-xs font-semibold text-white cursor-pointer"
          >
            + Kết nối {providerCode}
          </button>
        </div>
      )}
    </motion.div>
  );
}

function CopyableField({
  label,
  value,
  copyKey,
  copiedKey,
  onCopy,
}: {
  label: string;
  value: string;
  copyKey: string;
  copiedKey: string | null;
  onCopy: (key: string, val: string) => void;
}) {
  return (
    <div className="p-3 rounded-xl bg-[#090B10]/80 border border-white/[0.07] space-y-1">
      <p className="text-[11px] text-slate-400">{label}</p>
      <div className="flex items-center justify-between gap-2">
        <code className="font-mono text-[11px] text-cyan-300 truncate">{value}</code>
        <button
          type="button"
          onClick={() => onCopy(copyKey, value)}
          className="shrink-0 p-1.5 rounded-lg bg-white/[0.05] hover:bg-white/[0.1] text-slate-300 cursor-pointer"
          title="Sao chép"
        >
          {copiedKey === copyKey ? (
            <Check className="w-3.5 h-3.5 text-emerald-400" />
          ) : (
            <Copy className="w-3.5 h-3.5" />
          )}
        </button>
      </div>
    </div>
  );
}
