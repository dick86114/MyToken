import React from 'react';
import {
  Download,
  Smartphone,
  FolderDown,
  Sliders,
  ShieldAlert,
  ChevronRight,
} from 'lucide-react';
import { useLatestDownloads } from '../hooks/useLatestDownloads';

interface InstallSectionProps {
  onOpenGatekeeperModal: () => void;
}

export const InstallSection: React.FC<InstallSectionProps> = ({
  onOpenGatekeeperModal,
}) => {
  const downloads = useLatestDownloads();
  return (
    <section id="install" className="relative w-full bg-[#0a0e16]/80 py-14 lg:py-20">
      <div className="mx-auto max-w-[1200px] px-4 sm:px-6">
        {/* Section Header */}
        <div className="mb-8 flex max-w-2xl flex-col">
          <span className="mb-2 font-mono text-xs font-semibold uppercase tracking-widest text-[#abc7ff]">
            Install
          </span>
          <h2 className="font-headline-section tracking-tight text-[#F8FAFC]">安装</h2>
          <p className="mt-2 font-body-base text-[#c1c6d7]">
            macOS 14+ / Android 10+。macOS 三步安装，Android 下载 APK 或扫码迁移。
          </p>
        </div>

        {/* 3 Step Cards */}
        <div className="grid grid-cols-1 md:grid-cols-3 gap-6 mb-8">
          {/* Step 1 */}
          <div
            id="install-step-1"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all hover:bg-[#1c2028]"
          >
            <div>
              <div className="flex items-center justify-between mb-4">
                <span className="px-2.5 py-1 rounded-md bg-[#438fff] text-[#002959] font-mono text-xs font-bold">
                  STEP 01
                </span>
                <Download className="w-5 h-5 text-[#64748B]" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">下载 DMG 安装包</h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                自动选择匹配架构的 DMG。
              </p>
            </div>
            <div className="p-3 rounded-xl bg-[#0a0e16] text-[#94A3B8] font-mono text-xs flex items-center justify-between border border-white/5">
              <span>按设备架构自动选择</span>
              <span className="text-[#10B981] font-semibold">Apple Silicon / Intel</span>
            </div>
          </div>

          {/* Step 2 */}
          <div
            id="install-step-2"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all hover:bg-[#1c2028]"
          >
            <div>
              <div className="flex items-center justify-between mb-4">
                <span className="px-2.5 py-1 rounded-md bg-[#438fff] text-[#002959] font-mono text-xs font-bold">
                  STEP 02
                </span>
                <FolderDown className="w-5 h-5 text-[#64748B]" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">拖拽至 Applications</h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                双击 DMG，把 MyToken 拖入「应用程序」。
              </p>
            </div>
            <div className="p-3 rounded-xl bg-[#0a0e16] text-[#94A3B8] font-mono text-xs flex items-center justify-between border border-white/5">
              <span>/Applications</span>
              <span className="text-[#abc7ff] font-semibold">无需额外依赖</span>
            </div>
          </div>

          {/* Step 3 */}
          <div
            id="install-step-3"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all hover:bg-[#1c2028]"
          >
            <div>
              <div className="flex items-center justify-between mb-4">
                <span className="px-2.5 py-1 rounded-md bg-[#438fff] text-[#002959] font-mono text-xs font-bold">
                  STEP 03
                </span>
                <Sliders className="w-5 h-5 text-[#64748B]" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">添加凭证并调整主题</h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                在设置中添加凭证，按需调整主题与材质。
              </p>
            </div>
            <div className="p-3 rounded-xl bg-[#0a0e16] text-[#94A3B8] font-mono text-xs flex items-center justify-between border border-white/5">
              <span>验证后刷新</span>
              <span className="text-[#10B981] font-semibold">凭证本地保存</span>
            </div>
          </div>
        </div>

        <div className="mb-5 flex flex-col items-start gap-5 rounded-2xl border border-white/[0.08] bg-[#181c24]/90 p-5 shadow-xl md:flex-row md:items-center sm:p-6">
          <div className="w-12 h-12 rounded-xl bg-[#22c55e]/15 text-[#22c55e] flex items-center justify-center shrink-0">
            <Smartphone className="w-7 h-7" />
          </div>
          <div className="flex flex-col gap-1.5 grow">
            <h4 className="font-semibold text-lg text-[#F8FAFC]">Android 10+ 伴侣应用</h4>
            <p className="text-sm text-[#c1c6d7] leading-relaxed">
              稳定版或预览版 APK。6 套主题、大屏三栏、原版 / 琥珀 / 瓷白图标，
              支持扫码加密迁移与桌面小组件自动 / 手动刷新（WorkManager 调度）。
            </p>
            <p className="text-xs text-[#94A3B8] leading-relaxed">
              从 Mac「设置 → 迁移到 Android」扫码接收，或在凭证抽屉手动添加。
            </p>
          </div>
          <a
            href={downloads.android.url}
            target="_blank"
            rel="noopener noreferrer"
            className="shrink-0 px-4 py-2.5 rounded-xl bg-[#262a33] hover:bg-[#353942] text-[#F8FAFC] text-sm font-medium transition-colors border border-white/5 cursor-pointer flex items-center gap-1.5 shadow-sm"
          >
            <Download className="w-4 h-4" />
            <span>下载 APK</span>
            <span className="text-[#7bd0ff] font-mono text-xs">{downloads.android.version}</span>
          </a>
        </div>
        {/* macOS Gatekeeper Guide Banner */}
        <div
          id="gatekeeper-banner"
          className="flex flex-col items-start gap-5 rounded-2xl border border-white/[0.08] bg-[#181c24]/90 p-5 shadow-xl md:flex-row md:items-center sm:p-6"
        >
          <div className="w-12 h-12 rounded-xl bg-[#F59E0B]/15 text-[#F59E0B] flex items-center justify-center shrink-0">
            <ShieldAlert className="w-7 h-7" />
          </div>
          <div className="flex flex-col gap-1.5 grow">
            <h4 className="font-semibold text-lg text-[#F8FAFC]">
              macOS 首次运行提示
            </h4>
            <p className="text-sm text-[#c1c6d7] leading-relaxed">
              未签名构建首次打开可能被拦截。到
              <span className="text-[#abc7ff] font-medium">「系统设置 → 隐私与安全性」</span>
              点{' '}<span className="font-semibold text-[#F8FAFC]">「仍要打开」</span>。
            </p>
          </div>
          <button
            id="btn-open-gatekeeper-guide"
            onClick={onOpenGatekeeperModal}
            className="shrink-0 px-4 py-2.5 rounded-xl bg-[#262a33] hover:bg-[#353942] text-[#F8FAFC] text-sm font-medium transition-colors border border-white/5 cursor-pointer flex items-center gap-1.5 shadow-sm"
          >
            <span>查看图文教程</span>
            <ChevronRight className="w-4 h-4 text-[#94A3B8]" />
          </button>
        </div>
      </div>
    </section>
  );
};
