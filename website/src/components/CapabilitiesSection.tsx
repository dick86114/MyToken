import React, { useState } from 'react';
import {
  Monitor,
  Palette,
  RotateCw,
  BellRing,
  AlertTriangle,
  CheckCircle2,
  Smartphone,
  LayoutDashboard,
} from 'lucide-react';

interface CapabilitiesSectionProps {
  onTriggerNotification: (title: string, body: string) => void;
}

const THEME_COLORS = [
  { name: '默认', color: '#2f6fed' },
  { name: '经典琥珀', color: '#d9a441' },
  { name: '曜石钛灰', color: '#20242c' },
  { name: '峡湾雾蓝', color: '#4d7aa8' },
  { name: '松烟青瓷', color: '#4f8a78' },
  { name: '燕麦暖砂', color: '#b6926b' },
  { name: '暮雾丁香', color: '#8574b8' },
];

const MATERIALS = [
  { name: '纯色', caption: '只保留主题渐变，不添加纹理。' },
  { name: '棉纸', caption: '短纤维散在底面，带一点纸浆压纹。' },
  { name: '拉丝铝', caption: '细密横向发丝纹贯穿弹窗与卡片间隙。' },
  { name: '液态玻璃', caption: '透出桌面壁纸的颜色与轮廓，圆角处轻微折光。' },
  { name: '纸张褶皱', caption: '舒展折痕，一侧受光，一侧落下柔影。' },
];

export const CapabilitiesSection: React.FC<CapabilitiesSectionProps> = ({
  onTriggerNotification,
}) => {
  const [activeInterval, setActiveInterval] = useState('15 min 定时');
  const [activeMaterial, setActiveMaterial] = useState('液态玻璃');

  return (
    <section id="features" className="relative w-full py-14 lg:py-20">
      <div className="mx-auto max-w-[1200px] px-4 sm:px-6">
        {/* Section Header */}
        <div className="mb-9 flex max-w-2xl flex-col">
          <span className="mb-2 font-mono text-xs font-semibold uppercase tracking-widest text-[#abc7ff]">
            Capabilities
          </span>
          <h2 className="font-headline-section tracking-tight text-[#F8FAFC]">核心能力</h2>
          <p className="mt-2 font-body-base text-[#c1c6d7]">
            菜单栏、主题、小组件与 Android 伴侣，共用一套用量语义。
          </p>
        </div>

        {/* 4 Bento Grid Cards */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
          {/* Card 1: 菜单栏与用量语义 */}
          <div
            id="feature-card-1"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all duration-300 hover:bg-[#1c2028] sm:p-6 group"
          >
            <div>
              <div className="mb-4 flex h-10 w-10 items-center justify-center rounded-xl bg-[#38BDF8]/10 text-[#38BDF8] transition-transform group-hover:scale-110">
                <Monitor className="w-6 h-6" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">
                菜单栏与多凭证
              </h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                最多 5 个凭证同屏，进度、余额、状态分开显示；告警时自动切一次数字。
              </p>
            </div>

            {/* Micro Visual Asset */}
            <div className="p-3 rounded-xl bg-[#0a0e16] border border-white/5 flex flex-col gap-2">
              <div className="flex items-center justify-around gap-2 flex-wrap">
                <span className="px-2.5 py-1 rounded bg-[#1c2028] font-mono text-xs text-[#38BDF8] font-semibold border border-white/5">
                  ROU 42%
                </span>
                <span className="px-2.5 py-1 rounded bg-[#1c2028] font-mono text-xs text-[#10B981] font-semibold border border-white/5">
                  DS ¥12.3
                </span>
                <span className="px-2.5 py-1 rounded bg-[#1c2028] font-mono text-xs text-[#A78BFA] font-semibold border border-white/5">
                  GLM 35%
                </span>
                <span className="px-2.5 py-1 rounded bg-[#1c2028] font-mono text-xs text-[#F59E0B] font-semibold border border-[#F59E0B]/25">
                  CMD 82%
                </span>
                <span className="px-2.5 py-1 rounded bg-[#1c2028] font-mono text-xs text-[#FB923C] font-semibold border border-white/5">
                  VOL 18%
                </span>
              </div>
              <div className="flex items-center justify-between font-mono text-[10px] text-[#64748B]">
                <span>告警区间自动切数字一次</span>
                <span className="text-[#94A3B8]">模板色保持统一</span>
              </div>
            </div>
          </div>

          {/* Card 2: 主题系统与弹窗材质 */}
          <div
            id="feature-card-2"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all duration-300 hover:bg-[#1c2028] sm:p-6 group"
          >
            <div>
              <div className="mb-4 flex h-10 w-10 items-center justify-center rounded-xl bg-[#438fff]/20 text-[#abc7ff] transition-transform group-hover:scale-110">
                <Palette className="w-6 h-6" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">
                主题系统与弹窗材质
              </h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                7 套配色 × 明暗，5 种弹窗材质；液态玻璃取样桌面壁纸。
              </p>
            </div>

            {/* Micro Visual Asset */}
            <div className="p-3 rounded-xl bg-[#0a0e16] border border-white/5 flex flex-col gap-2.5">
              <div className="flex items-center justify-between gap-1">
                {THEME_COLORS.map((theme) => (
                  <div key={theme.name} className="flex flex-col items-center gap-1">
                    <span
                      className="w-5 h-5 rounded-full border border-white/20"
                      style={{ backgroundColor: theme.color }}
                    />
                    <span className="font-mono text-[9px] text-[#64748B] hidden sm:block">
                      {theme.name.slice(0, 2)}
                    </span>
                  </div>
                ))}
              </div>
              <div className="flex items-center gap-1.5 flex-wrap">
                {MATERIALS.map((material) => (
                  <button
                    key={material.name}
                    onClick={() => setActiveMaterial(material.name)}
                    className={`px-2 py-0.5 rounded font-mono text-[10px] transition-colors cursor-pointer border ${
                      activeMaterial === material.name
                        ? 'bg-[#438fff]/20 text-[#abc7ff] border-[#438fff]/35'
                        : 'bg-[#1c2028] text-[#64748B] border-white/5 hover:text-white'
                    }`}
                  >
                    {material.name}
                  </button>
                ))}
              </div>
              <p className="font-body-small text-[#94A3B8] min-h-[18px]">
                {MATERIALS.find((item) => item.name === activeMaterial)?.caption}
              </p>
            </div>
          </div>

          {/* Card 3: 刷新、提醒与更新检测 */}
          <div
            id="feature-card-3"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all duration-300 hover:bg-[#1c2028] sm:p-6 group"
          >
            <div>
              <div className="mb-4 flex h-10 w-10 items-center justify-center rounded-xl bg-[#7bd0ff]/10 text-[#7bd0ff] transition-transform group-hover:scale-110">
                <RotateCw className="w-6 h-6" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">
                刷新、提醒与更新检测
              </h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                1 / 5 / 15 / 30 分钟刷新，80% / 95% 告警；Android 更新校验 SHA-256。
              </p>
            </div>

            {/* Micro Visual Asset */}
            <div className="p-3 rounded-xl bg-[#0a0e16] border border-white/5 flex flex-col gap-2.5">
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2">
                  <CheckCircle2 className="w-4 h-4 text-[#10B981]" />
                  <span className="font-mono text-xs text-[#94A3B8]">
                    刷新间隔: <span className="text-[#F8FAFC]">{activeInterval}</span>
                  </span>
                </div>
                <div className="flex items-center gap-1">
                  {['1m', '5m', '15m', '30m'].map((it) => (
                    <button
                      key={it}
                      onClick={() => setActiveInterval(`${it} 定时`)}
                      className={`px-2 py-0.5 rounded font-mono text-[11px] transition-colors cursor-pointer ${
                        activeInterval.startsWith(it)
                          ? 'bg-[#7bd0ff]/20 text-[#7bd0ff] font-semibold border border-[#7bd0ff]/30'
                          : 'text-[#64748B] hover:text-white'
                      }`}
                    >
                      {it}
                    </button>
                  ))}
                </div>
              </div>
              <div className="flex items-center justify-between gap-2 font-mono text-[10px] text-[#64748B]">
                <span>latest.json</span>
                <span>→ GitHub API</span>
                <span>→ releases.atom</span>
                <span className="text-[#10B981]">SHA-256 ✓</span>
                <span className="sr-only">Android 更新检测链路</span>
              </div>
              <button
                onClick={() =>
                  onTriggerNotification(
                    'GLM Coding 5 小时用量已达到 82%',
                    '系统通知 · 同一刷新周期内不会重复提醒，敏感 Key 已自动隐匿。'
                  )
                }
                title="点击测试触发系统通知"
                className="p-2 rounded-lg bg-[#0a0e16] border border-white/5 flex items-center gap-2 cursor-pointer hover:border-[#F59E0B]/40 transition-colors text-left"
              >
                <AlertTriangle className="w-4 h-4 text-[#F59E0B] shrink-0" />
                <span className="text-[11px] text-[#F8FAFC]">用量跨入告警区间 · 点击模拟通知</span>
                <BellRing className="w-3.5 h-3.5 text-[#F59E0B] ml-auto" />
              </button>
            </div>
          </div>

          {/* Card 4: 桌面小组件与 Android 伴侣 */}
          <div
            id="feature-card-4"
            className="flex flex-col justify-between rounded-2xl border border-white/[0.06] bg-[#181c24]/90 p-5 shadow-md transition-all duration-300 hover:bg-[#1c2028] sm:p-6 group"
          >
            <div>
              <div className="mb-4 flex h-10 w-10 items-center justify-center rounded-xl bg-[#10B981]/10 text-[#10B981] transition-transform group-hover:scale-110">
                <Smartphone className="w-6 h-6" />
              </div>
              <h3 className="mb-1.5 font-title-card text-[#F8FAFC]">
                桌面小组件与 Android 伴侣
              </h3>
              <p className="mb-4 font-body-base leading-relaxed text-[#c1c6d7]">
                macOS 单凭证 / 总览小组件；Android 多主题、三栏布局与扫码迁移。
              </p>
            </div>

            {/* Micro Visual Asset */}
            <div className="p-3 rounded-xl bg-[#0a0e16] border border-white/5 grid grid-cols-3 gap-2">
              <div className="rounded-lg bg-[#1c2028] border border-white/5 p-2">
                <LayoutDashboard className="w-4 h-4 text-[#7bd0ff] mb-1.5" />
                <div className="font-mono text-[10px] text-[#94A3B8]">桌面小组件</div>
                <div className="font-mono text-[11px] text-[#F8FAFC] mt-0.5">单凭证 / 总览</div>
              </div>
              <div className="rounded-lg bg-[#1c2028] border border-white/5 p-2">
                <Smartphone className="w-4 h-4 text-[#10B981] mb-1.5" />
                <div className="font-mono text-[10px] text-[#94A3B8]">Android 主题</div>
                <div className="font-mono text-[11px] text-[#F8FAFC] mt-0.5">6 套配色</div>
              </div>
              <div className="rounded-lg bg-[#1c2028] border border-white/5 p-2">
                <div className="flex items-center gap-1 mb-1.5">
                  <span className="w-3.5 h-3.5 rounded-[4px] bg-[#25324a] border border-[#4f8dff]/50" />
                  <span className="w-3.5 h-3.5 rounded-[4px] bg-[#e6b84f]" />
                  <span className="w-3.5 h-3.5 rounded-[4px] bg-white border border-black/20" />
                </div>
                <div className="font-mono text-[10px] text-[#94A3B8]">应用图标</div>
                <div className="font-mono text-[11px] text-[#F8FAFC] mt-0.5">原版 / 琥珀 / 瓷白</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
};
