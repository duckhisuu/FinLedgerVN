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
  Copy,
  Eye,
  EyeOff,
  KeyRound,
  Landmark,
  Link2,
  Loader2,
  Mail,
  RefreshCw,
  ShieldCheck,
  Smartphone,
  Sparkles,
  Unlink,
} from 'lucide-react';
import {
  ConnectedSourceTelemetry,
  GmailSyncRunResult,
  GmailSyncStatus,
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

  // Advanced / Technical Bridge accordion & credentials
  const [showAdvancedBridge, setShowAdvancedBridge] = useState(false);
  const [showToken, setShowToken] = useState(false);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [rotatingToken, setRotatingToken] = useState(false);
  const [tokenError, setTokenError] = useState<string | null>(null);
  const [guideTab, setGuideTab] = useState<'IOS' | 'ANDROID' | 'EMAIL'>('IOS');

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

  return (
    <div className="space-y-6 pb-8">
      {/* Clean Consumer Fintech Header */}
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
              Đồng bộ giao dịch tự động
            </span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-[#F8FAFC]">
            Kết nối Ngân hàng &amp; Ví điện tử
          </h1>
          <p className="text-xs sm:text-sm text-[#94A3B8] mt-1 max-w-2xl">
            Kết nối Gmail để tự động ghi nhận biến động số dư Vietcombank và Ví MoMo chỉ với 1 cú bấm — không cần cài app phụ hay cấu hình trên điện thoại.
          </p>
        </div>

        <button
          type="button"
          onClick={() => loadAll(true)}
          disabled={refreshing}
          className="px-3.5 py-2 rounded-xl bg-white/[0.04] hover:bg-white/[0.08] border border-white/[0.08] text-xs font-medium text-slate-200 flex items-center gap-2 transition-colors cursor-pointer"
        >
          <RefreshCw className={`w-3.5 h-3.5 text-emerald-400 ${refreshing ? 'animate-spin' : ''}`} />
          <span>Làm mới</span>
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

      {/* Primary Hero Card: 1-Click Gmail Auto-Sync */}
      <motion.div
        initial={{ opacity: 0, y: 12 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.35 }}
        className="bento-card p-5 sm:p-6 border border-emerald-500/20 bg-gradient-to-br from-[#0F1722] via-[#0B1019] to-[#0B1315]"
      >
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-5">
          <div className="space-y-2.5 max-w-2xl">
            <div className="flex flex-wrap items-center gap-2">
              <div className="w-10 h-10 rounded-2xl bg-emerald-500/15 border border-emerald-500/30 flex items-center justify-center">
                <Mail className="w-5 h-5 text-emerald-400" />
              </div>
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-base sm:text-lg font-bold text-[#F8FAFC]">
                    Tự động qua Gmail
                  </h2>
                  <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-semibold bg-emerald-500/15 text-emerald-300 border border-emerald-500/25">
                    <Sparkles className="w-3 h-3" />
                    Khuyên dùng · 1 cú bấm
                  </span>
                </div>
                <p className="text-xs text-[#94A3B8] mt-0.5">
                  Tự động đọc email thông báo biến động từ Vietcombank và biên lai MoMo mỗi 2 phút, chống trùng lặp và tự động tạo ví nếu bạn chưa tạo.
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
                        ? 'Cần đăng nhập lại'
                        : 'Đang đồng bộ tự động'}
                    </span>
                  </div>
                  <span className="font-mono text-[11px] tabular-nums text-slate-400">
                    Đã đồng bộ: {gmailStatus.totalEmailsSynced} email
                  </span>
                </div>

                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] text-slate-400">
                  <span>
                    Lần kiểm tra gần nhất:{' '}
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
                  Chỉ lọc thư VCB &amp; MoMo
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
                Chỉ xin quyền đọc tối thiểu (<code className="font-mono text-slate-300">gmail.readonly</code>), bỏ qua hoàn toàn email cá nhân &amp; quảng cáo; token được mã hóa AES-256-GCM.
              </span>
            </p>
          </div>

          {/* Right CTA Area */}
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

      {/* Row 1: Connected Telemetry Cards (VCB Emerald & MoMo Rose) */}
      {loading ? (
        <div className="py-16 flex justify-center">
          <Loader2 className="w-6 h-6 animate-spin text-emerald-400" />
        </div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
          <SourceTelemetryCard
            providerCode="VCB"
            title="Vietcombank Digibank"
            subtitle="Email Alert · OTT Push · SMS"
            accent="emerald"
            icon={<Landmark className="w-5 h-5 text-emerald-400" />}
            source={vcbSource}
            hideBalance={hideBalance}
            onConfigure={() => openConnectModal('VCB')}
          />
          <SourceTelemetryCard
            providerCode="MOMO"
            title="Ví điện tử MoMo"
            subtitle="Email Biên lai · Thông báo App"
            accent="rose"
            icon={<Smartphone className="w-5 h-5 text-pink-400" />}
            source={momoSource}
            hideBalance={hideBalance}
            onConfigure={() => openConnectModal('MOMO')}
          />
        </div>
      )}

      {/* Row 2: Real Synced Ingestion Audit Stream */}
      <motion.div
        initial={{ opacity: 0, y: 14 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.4, delay: 0.08 }}
        className="bento-card p-5 sm:p-6 flex flex-col gap-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-white/[0.06]">
          <div className="flex items-center gap-2.5">
            <div className="w-9 h-9 rounded-xl bg-emerald-500/10 border border-emerald-500/25 flex items-center justify-center">
              <Activity className="w-4 h-4 text-emerald-400" />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-[#F8FAFC]">
                Nhật ký giao dịch đã tự động ghi nhận
              </h2>
              <p className="text-[11px] text-[#94A3B8]">
                Các giao dịch từ Gmail và thiết bị được tự động phân loại và chống trùng lặp tại đây
              </p>
            </div>
          </div>
          <span className="font-mono text-[10px] px-2.5 py-1 rounded-full bg-white/[0.04] border border-white/[0.08] text-slate-300">
            {events.length} giao dịch đã đồng bộ
          </span>
        </div>

        {events.length === 0 ? (
          <div className="flex flex-col items-center justify-center py-12 px-6 text-center space-y-3 rounded-xl bg-[#090B10]/60 border border-dashed border-white/[0.08]">
            <div className="w-12 h-12 rounded-2xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-center">
              <ArrowLeftRight className="w-5 h-5 text-slate-400" />
            </div>
            <div className="space-y-1 max-w-md">
              <p className="text-sm font-semibold text-slate-200">
                Chưa có giao dịch tự động nào
              </p>
              <p className="text-xs text-slate-400 leading-relaxed">
                Sau khi kết nối Gmail ở phía trên, mọi email biến động số dư từ Vietcombank hoặc biên lai MoMo sẽ tự động xuất hiện tại đây và trên Sổ giao dịch.
              </p>
            </div>
          </div>
        ) : (
          <div className="space-y-2.5 max-h-[420px] overflow-y-auto pr-1">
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
                        <span className="text-xs font-semibold text-slate-100 truncate max-w-[300px]">
                          {ev.description || ev.walletName}
                        </span>
                      </div>
                      <div className="flex flex-wrap items-center gap-2 text-[11px] text-slate-400">
                        <span className="font-mono text-[10px]">
                          {new Date(ev.createdAt).toLocaleString('vi-VN')}
                        </span>
                        {ev.extractedReferenceCode && (
                          <span className="font-mono text-[10px] text-cyan-300 bg-cyan-500/10 px-1.5 py-0.5 rounded">
                            Ref: {ev.extractedReferenceCode}
                          </span>
                        )}
                        <div className="flex items-center gap-1">
                          {sourceChannels.map((ch) => (
                            <span
                              key={ch}
                              className="font-mono text-[9px] px-1.5 py-0.5 rounded bg-emerald-500/10 text-emerald-300 border border-emerald-500/20"
                            >
                              {ch}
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
                        showCurrencySymbol={false}
                        hideBalance={hideBalance}
                        className={`text-sm font-bold ${
                          isTransfer
                            ? 'text-cyan-300'
                            : isIn
                              ? 'text-emerald-400'
                              : 'text-rose-400'
                        }`}
                      />
                      <span className="font-mono text-[10px] text-slate-400">VND</span>
                    </div>
                    <span className="font-mono text-[9px] text-slate-500">
                      #{ev.journalEntryId.slice(0, 8)}
                    </span>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </motion.div>

      {/* Row 3: Collapsible Advanced Technical Bridge Section (hidden by default) */}
      <div className="bento-card overflow-hidden">
        <button
          type="button"
          onClick={() => setShowAdvancedBridge((v) => !v)}
          className="w-full p-4 sm:px-6 flex items-center justify-between gap-3 text-left hover:bg-white/[0.02] transition-colors cursor-pointer"
        >
          <div className="flex items-center gap-3">
            <div className="w-8 h-8 rounded-xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-center">
              <Link2 className="w-4 h-4 text-slate-400" />
            </div>
            <div>
              <p className="text-xs sm:text-sm font-semibold text-slate-200">
                Cấu hình nâng cao (Thông báo điện thoại / Webhook)
              </p>
              <p className="text-[11px] text-slate-400">
                Tùy chọn dành cho người dùng muốn chuyển tiếp tức thì từ iOS Shortcuts hoặc Android Forwarder
              </p>
            </div>
          </div>
          <ChevronDown
            className={`w-4 h-4 text-slate-400 transition-transform ${
              showAdvancedBridge ? 'rotate-180' : ''
            }`}
          />
        </button>

        {showAdvancedBridge && (
          <div className="px-5 pb-5 sm:px-6 sm:pb-6 pt-2 border-t border-white/[0.06] space-y-4">
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              <CopyableField
                label="Mobile Bridge Endpoint (iOS / Android)"
                value={mobileBridgeUrl}
                copyKey="mobile-url"
                copiedKey={copiedKey}
                onCopy={copyValue}
              />
              <CopyableField
                label="Inbound Email Webhook"
                value={inboundEmailUrl}
                copyKey="email-url"
                copiedKey={copiedKey}
                onCopy={copyValue}
              />
            </div>

            <div className="p-3.5 rounded-xl bg-[#090B10]/80 border border-white/[0.07] space-y-2">
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-medium text-slate-300 flex items-center gap-1.5">
                  <KeyRound className="w-3.5 h-3.5 text-emerald-400" />
                  <span>
                    Header <code className="font-mono text-emerald-300">X-Bridge-Token</code>
                  </span>
                </span>
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => setShowToken((v) => !v)}
                    className="p-1 rounded-lg text-slate-400 hover:text-slate-200 hover:bg-white/[0.06] cursor-pointer"
                    title={showToken ? 'Ẩn token' : 'Hiện token'}
                  >
                    {showToken ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                  </button>
                  <button
                    type="button"
                    onClick={handleRotateToken}
                    disabled={!activeBridgeToken || rotatingToken}
                    className="text-[11px] px-2 py-0.5 rounded-md bg-white/[0.05] hover:bg-white/[0.1] text-slate-300 disabled:opacity-40 cursor-pointer"
                  >
                    {rotatingToken ? '...' : 'Cấp lại token'}
                  </button>
                </div>
              </div>
              {tokenError && <p className="text-[11px] text-rose-400">{tokenError}</p>}
              <div className="flex items-center justify-between gap-2">
                <code className="font-mono text-xs text-slate-100 truncate">
                  {activeBridgeToken
                    ? showToken
                      ? activeBridgeToken
                      : `${activeBridgeToken.slice(0, 8)}••••••••••••••••${activeBridgeToken.slice(-4)}`
                    : 'Liên kết VCB hoặc MoMo để nhận Token bảo mật'}
                </code>
                {activeBridgeToken && (
                  <button
                    type="button"
                    onClick={() => copyValue('token', activeBridgeToken)}
                    className="shrink-0 px-2.5 py-1 rounded-lg bg-emerald-500/15 border border-emerald-500/30 text-emerald-300 text-[11px] font-medium flex items-center gap-1 hover:bg-emerald-500/25 cursor-pointer"
                  >
                    {copiedKey === 'token' ? <Check className="w-3 h-3" /> : <Copy className="w-3 h-3" />}
                    <span>{copiedKey === 'token' ? 'Đã chép' : 'Copy'}</span>
                  </button>
                )}
              </div>
            </div>

            <div className="space-y-2.5">
              <div className="flex items-center gap-1 p-1 rounded-xl bg-white/[0.03] border border-white/[0.06]">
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
                    {tab === 'IOS' ? 'iOS Shortcuts' : tab === 'ANDROID' ? 'Android Forwarder' : 'Email Filter'}
                  </button>
                ))}
              </div>

              <div className="p-3.5 rounded-xl bg-[#090B10]/80 border border-white/[0.06] text-xs text-slate-300 space-y-2 leading-relaxed">
                {guideTab === 'IOS' && (
                  <>
                    <p>1. Mở ứng dụng <strong className="text-white">Phím tắt (Shortcuts) → Tự động hóa → Tin nhắn</strong>.</p>
                    <p>2. Chọn người gửi từ <code className="font-mono text-emerald-300">Vietcombank</code> hoặc <code className="font-mono text-pink-300">MoMo</code>, bật <strong className="text-white">Chạy ngay lập tức</strong>.</p>
                    <p>3. Action <strong className="text-white">Lấy nội dung của URL</strong> (Method: <code className="font-mono">POST</code>), thêm header <code className="font-mono text-emerald-300">X-Bridge-Token</code> và JSON body <code className="font-mono">{'{"rawMessage": "..."}'}</code>.</p>
                  </>
                )}
                {guideTab === 'ANDROID' && (
                  <>
                    <p>1. Cài <strong className="text-white">Notification Forwarder / MacroDroid</strong> cấp quyền đọc thông báo.</p>
                    <p>2. Lọc ứng dụng <code className="font-mono text-emerald-300">com.VCB</code> &amp; <code className="font-mono text-pink-300">com.mservice.momotransfer</code>.</p>
                    <p>3. Gửi HTTP POST Webhook tới endpoint trên kèm header <code className="font-mono text-emerald-300">X-Bridge-Token</code>.</p>
                  </>
                )}
                {guideTab === 'EMAIL' && (
                  <>
                    <p>1. Thiết lập Google Apps Script hoặc Email Worker chuyển tiếp thư từ <code className="font-mono text-emerald-300">VCBDigibank@vietcombank.com.vn</code> hoặc biên lai MoMo.</p>
                    <p>2. POST JSON <code className="font-mono">{'{"sender", "subject", "body"}'}</code> tới endpoint Inbound Email kèm <code className="font-mono text-emerald-300">X-Bridge-Token</code>.</p>
                    <p>3. Hệ thống tự gộp kênh <code className="font-mono text-cyan-300">MOBILE_PUSH,EMAIL</code> nếu thông báo đã đến trong vòng 5 phút.</p>
                  </>
                )}
              </div>
            </div>
          </div>
        )}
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
                  Ví Sổ cái liên kết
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
              className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-medium border ${
                isEmerald
                  ? 'bg-emerald-500/10 text-emerald-300 border-emerald-500/25'
                  : 'bg-pink-500/10 text-pink-300 border-pink-500/25'
              }`}
            >
              <span className={`w-1.5 h-1.5 rounded-full animate-pulse ${dotColor}`} />
              Đang hoạt động
            </span>
          ) : (
            <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] text-zinc-400 bg-white/[0.04] border border-white/[0.08]">
              Chưa liên kết
            </span>
          )}
        </div>
      </div>

      {source ? (
        <>
          <div className="grid grid-cols-2 gap-3.5 p-3.5 rounded-xl bg-[#090B10]/75 border border-white/[0.06]">
            <div>
              <p className="text-[11px] text-slate-400">Số dư trên sổ FinLedger</p>
              <div className="mt-1 flex items-center gap-1.5">
                <AnimatedCurrency
                  value={source.ledgerBalance}
                  showCurrencySymbol={false}
                  hideBalance={hideBalance}
                  className="text-lg sm:text-xl font-bold text-[#F8FAFC]"
                />
                <span className="font-mono text-[10px] px-1.5 py-0.5 rounded bg-white/[0.06] text-slate-400">
                  VND
                </span>
              </div>
            </div>

            <div>
              <p className="text-[11px] text-slate-400">Số dư thực tế báo về</p>
              {source.lastReportedBalance !== null ? (
                <div className="mt-1 flex items-center gap-1.5">
                  <AnimatedCurrency
                    value={source.lastReportedBalance}
                    showCurrencySymbol={false}
                    hideBalance={hideBalance}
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
                  <span className="inline-flex items-center gap-1 text-[11px] font-medium px-2.5 py-1 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/25">
                    <CheckCircle2 className="w-3.5 h-3.5" />
                    Khớp số dư (<span className="font-mono tabular-nums">Δ = 0 VND</span>)
                  </span>
                ) : (
                  <span className="inline-flex items-center gap-1 text-[11px] font-medium px-2.5 py-1 rounded-full bg-amber-500/10 text-amber-300 border border-amber-500/25">
                    <AlertTriangle className="w-3.5 h-3.5" />
                    Lệch <span className="font-mono tabular-nums">Δ = {formatVndPlain(source.reconciliationDelta)} VND</span>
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
            Chưa liên kết {providerCode}. Thêm tài khoản thủ công hoặc để Gmail tự tạo ví khi có email đầu tiên.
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
