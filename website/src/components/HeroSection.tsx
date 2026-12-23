import React from 'react';
import { MenuBarSimulator } from './MenuBarSimulator';
import {
  Download,
  Smartphone,
  CloudOff,
  LayoutGrid,
  Layers,
  History,
} from 'lucide-react';
import { useLatestDownloads } from '../hooks/useLatestDownloads';

interface HeroSectionProps {
  onOpenSettings: () => void;
  onTriggerNotification: (title: string, body: string) => void;
}

export const HeroSection: React.FC<HeroSectionProps> = ({
  onOpenSettings,
  onTriggerNotification,
}) => {
  const downloads = useLatestDownloads();
  return (
    <section className="relative flex w-full flex-col items-center overflow-hidden py-10 lg:py-14">
      {/* Background ambient lighting */}
      <div className="absolute inset-0 pointer-events-none bg-[radial-gradient(ellipse_80%_50%_at_50%_-10%,rgba(0,128,255,0.12),rgba(15,19,28,0))] z-0" />

      <div className="max-w-[1200px] mx-auto px-4 sm:px-6 w-full flex flex-col items-center text-center relative z-10">
        {/* Top Tagline Badge */}
        <div
          id="hero-top-badge"
          className="mb-5 inline-flex items-center gap-2 rounded-full border border-white/10 bg-[#262a33]/90 px-3 py-1 font-mono text-xs text-[#7bd0ff] shadow-sm"
        >
          <span className="w-2 h-2 rounded-full bg-[#10B981] animate-pulse" />
          <span>macOS 14+ 与 Android 10+ · 本地运行，无云端中转</span>
        </div>

        {/* Main Headline */}
        <h1
          id="hero-headline"
          className="mx-auto mb-3 max-w-4xl font-headline-hero tracking-tight text-[#F8FAFC]"
        >
          在菜单栏看清每个{' '}
          <span className="text-transparent bg-clip-text bg-gradient-to-r from-[#abc7ff] via-[#7bd0ff] to-[#c0c1ff]">
            AI 账户的额度
          </span>
        </h1>

        {/* Subheadline */}
        <p className="mx-auto mb-7 max-w-2xl font-body-large leading-relaxed text-[#c1c6d7]">
          本地运行的 macOS 菜单栏 + Android 用量监控。
          <br className="hidden sm:block" />
          12 家供应商、7 套配色与 5 种弹窗材质，一次看清额度、余额与重置时间。
        </p>

        {/* Primary & Secondary CTAs */}
        <div className="mb-8 flex flex-wrap items-center justify-center gap-4">
          <a
            id="hero-download-btn"
            href={downloads.macos.url}
            target="_blank"
            rel="noopener noreferrer"
            className="group relative inline-flex items-center gap-2.5 px-6 py-3 rounded-xl bg-[#438fff] hover:bg-[#00a6e0] text-[#002959] text-sm sm:text-base font-semibold shadow-[0_0_30px_0_rgba(67,143,255,0.4)] transition-all duration-200 hover:scale-[1.02] active:scale-[0.98] cursor-pointer"
          >
            <Download className="w-5 h-5 transition-transform group-hover:-translate-y-0.5" />
            <span>下载 MyToken.dmg</span>
            <span className="text-[#002959]/80 font-mono text-xs">{downloads.macos.version} · macOS 14+</span>
          </a>
          <a
            id="hero-android-btn"
            href={downloads.android.url}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-2 px-5 py-3 rounded-xl bg-[#262a33] hover:bg-[#353942] text-[#F8FAFC] text-sm sm:text-base font-medium shadow-md transition-colors duration-200 border border-white/5 group"
          >
            <Smartphone className="w-4 h-4 text-[#94A3B8] group-hover:text-[#abc7ff]" />
            <span>下载 Android App</span>
            <span className="text-[#7bd0ff] font-mono text-xs">{downloads.android.version}</span>
          </a>
        </div>

        {/* Trust Badges */}
        <div className="mb-10 grid w-full max-w-3xl grid-cols-2 gap-3 md:grid-cols-4">
          {[
            { icon: CloudOff, label: '本地运行', color: '#10B981' },
            { icon: LayoutGrid, label: '12 家供应商', color: '#38BDF8' },
            { icon: Layers, label: '7 套配色 × 明暗', color: '#7bd0ff' },
            { icon: History, label: '5 种弹窗材质', color: '#c0c1ff' },
          ].map(({ icon: Icon, label, color }) => (
            <div
              key={label}
              className="flex items-center justify-center gap-2 rounded-xl border border-white/5 bg-[#181c24]/90 p-2.5 shadow-sm"
            >
              <Icon className="h-4 w-4 shrink-0" style={{ color }} />
              <span className="whitespace-nowrap font-mono text-xs text-[#dfe2ee]">{label}</span>
            </div>
          ))}
        </div>

        {/* Interactive macOS Menu Bar & Popover Simulator */}
        <MenuBarSimulator
          onOpenSettings={onOpenSettings}
          onTriggerNotification={onTriggerNotification}
        />
      </div>
    </section>
  );
};
