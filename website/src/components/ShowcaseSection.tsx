import React, { useState } from 'react';
import { Monitor, Moon, Palette, Smartphone, Sun } from 'lucide-react';

interface Shot {
  id: string;
  label: string;
  icon: React.ReactNode;
  src: string;
  alt: string;
  caption: string;
}

const MAC_SHOTS: Shot[] = [
  {
    id: 'popover-light',
    label: '用量弹窗 · 浅色',
    icon: <Sun className="w-3.5 h-3.5" />,
    src: '/screenshots/popover-light.webp',
    alt: 'MyToken macOS 用量弹窗浅色液态玻璃效果',
    caption: '浅色外观 + 液态玻璃：弹窗底面取样桌面壁纸，卡片保持不透明。',
  },
  {
    id: 'popover-dark',
    label: '用量弹窗 · 深色',
    icon: <Moon className="w-3.5 h-3.5" />,
    src: '/screenshots/popover-dark.webp',
    alt: 'MyToken macOS 用量弹窗深色液态玻璃效果',
    caption: '深色外观下同一套布局；4 个演示账户展示套餐、余额与月度额度。',
  },
  {
    id: 'theme-light',
    label: '主题设置 · 浅色',
    icon: <Palette className="w-3.5 h-3.5" />,
    src: '/screenshots/theme-settings-light.webp',
    alt: 'MyToken 主题设置页浅色布局',
    caption: '7 套配色一行、5 种材质一行，右侧实时预览随选项即时更新。',
  },
  {
    id: 'theme-dark',
    label: '主题设置 · 深色',
    icon: <Monitor className="w-3.5 h-3.5" />,
    src: '/screenshots/theme-settings-dark.webp',
    alt: 'MyToken 主题设置页深色布局',
    caption: '聚焦环 / 进度环、线条 / 刻度进度条与弹窗材质均可独立切换。',
  },
];

const ANDROID_SHOTS = [
  {
    src: '/screenshots/android-home-light.webp',
    alt: 'MyToken Android 首页浅色主题',
    label: 'Android 首页 · 浅色',
    caption: '经典琥珀 · 精密票券装饰',
  },
  {
    src: '/screenshots/android-home-dark.webp',
    alt: 'MyToken Android 首页深色主题',
    label: 'Android 首页 · 深色',
    caption: '列表 / 网格密度与深浅色',
  },
  {
    src: '/screenshots/android-theme-light.webp',
    alt: 'MyToken Android 主题设置页',
    label: 'Android 主题设置',
    caption: '6 套配色与 5 种报告装饰',
  },
  {
    src: '/screenshots/android-icons-light.webp',
    alt: 'MyToken Android 应用图标原版、琥珀与瓷白',
    label: '应用图标套装',
    caption: '原版 / 琥珀 / 瓷白',
  },
];

export const ShowcaseSection: React.FC = () => {
  const [activeId, setActiveId] = useState(MAC_SHOTS[0].id);
  const active = MAC_SHOTS.find((shot) => shot.id === activeId) ?? MAC_SHOTS[0];

  return (
    <section id="showcase" className="w-full py-16 lg:py-24 relative">
      <div className="max-w-[1200px] mx-auto px-4 sm:px-6">
        <div className="flex flex-col mb-10 max-w-2xl">
          <span className="font-mono text-xs text-[#c0c1ff] uppercase tracking-widest mb-2 font-semibold">
            Interface Preview
          </span>
          <h2 className="font-headline-section text-[#F8FAFC] tracking-tight">
            同一套用量，七种配色与五种材质
          </h2>
          <p className="font-body-large text-[#c1c6d7] mt-3">
            截图来自当前版本的界面渲染，使用演示账户与模拟数据。液态玻璃会读取桌面壁纸，
            在不同壁纸下呈现不同的折射与颜色。
          </p>
        </div>

        <div className="rounded-3xl bg-[#181c24]/90 border border-white/[0.08] shadow-2xl p-4 sm:p-6">
          <div className="flex flex-wrap items-center gap-2 mb-4">
            {MAC_SHOTS.map((shot) => {
              const isActive = shot.id === activeId;
              return (
                <button
                  key={shot.id}
                  onClick={() => setActiveId(shot.id)}
                  className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg font-mono text-[11px] sm:text-xs transition-colors cursor-pointer border ${
                    isActive
                      ? 'bg-[#438fff]/15 text-[#abc7ff] border-[#438fff]/35'
                      : 'bg-[#0a0e16] text-[#94A3B8] border-white/5 hover:text-white hover:border-white/15'
                  }`}
                >
                  {shot.icon}
                  <span>{shot.label}</span>
                </button>
              );
            })}
          </div>

          <div className="relative w-full min-h-[320px] sm:min-h-[520px] rounded-2xl bg-[radial-gradient(ellipse_at_center,rgba(67,143,255,0.16),rgba(10,14,22,0.9))] border border-white/5 flex items-center justify-center p-3 sm:p-6 overflow-hidden">
            <img
              key={active.id}
              src={active.src}
              alt={active.alt}
              className="max-h-[420px] sm:max-h-[600px] w-auto max-w-full object-contain rounded-xl drop-shadow-[0_24px_48px_rgba(0,0,0,0.55)] animate-fadeIn"
              loading="lazy"
            />
          </div>
          <p className="font-body-small text-[#94A3B8] mt-3">{active.caption}</p>
        </div>

        <div className="mt-8 flex items-center gap-2 text-[#7bd0ff]">
          <Smartphone className="w-4 h-4" />
          <span className="font-mono text-xs uppercase tracking-widest">Android Companion</span>
        </div>
        <div className="mt-3 grid grid-cols-2 lg:grid-cols-4 gap-3 sm:gap-4">
          {ANDROID_SHOTS.map((shot) => (
            <figure
              key={shot.src}
              className="rounded-2xl bg-[#181c24]/90 border border-white/[0.06] p-2.5 sm:p-3 shadow-md"
            >
              <div className="rounded-xl overflow-hidden bg-[#0a0e16] border border-white/5 flex items-center justify-center h-[260px] sm:h-[300px]">
                <img
                  src={shot.src}
                  alt={shot.alt}
                  className="h-full w-auto max-w-full object-contain"
                  loading="lazy"
                />
              </div>
              <figcaption className="mt-2.5">
                <div className="text-xs sm:text-sm font-semibold text-[#F8FAFC]">{shot.label}</div>
                <div className="font-body-small text-[#94A3B8] mt-0.5">{shot.caption}</div>
              </figcaption>
            </figure>
          ))}
        </div>
      </div>
    </section>
  );
};
