import React, { useState } from 'react';
import {
  Laptop,
  Server,
  ArrowRight,
  Ban,
  Key,
  KeyRound,
  EyeOff,
  Trash2,
  Lock,
  Activity,
  CheckCircle2,
} from 'lucide-react';

export const SecuritySection: React.FC = () => {
  const [testingHandshake, setTestingHandshake] = useState(false);
  const [handshakeResult, setHandshakeResult] = useState<string | null>(null);

  const runHandshakeTest = () => {
    setTestingHandshake(true);
    setHandshakeResult(null);

    setTimeout(() => {
      setTestingHandshake(false);
      setHandshakeResult('本地检查完成：请求只发往已配置的供应商接口，无云端中转（模拟）');
    }, 800);
  };

  return (
    <section id="privacy" className="relative w-full py-14 lg:py-20">
      <div className="mx-auto max-w-[1200px] px-4 sm:px-6">
        {/* Section Header */}
        <div className="mb-8 flex max-w-2xl flex-col">
          <span className="mb-2 font-mono text-xs font-semibold uppercase tracking-widest text-[#10B981]">
            Privacy
          </span>
          <h2 className="font-headline-section tracking-tight text-[#F8FAFC]">
            本地运行，凭证不出本机
          </h2>
          <p className="mt-2 font-body-base text-[#c1c6d7]">
            没有云端账号与中转服务器；迁移只走局域网密文。
          </p>
        </div>

        {/* Trust Architecture Diagram Card */}
        <div className="mb-8 flex flex-col gap-5 rounded-3xl border border-white/[0.08] bg-[#181c24]/90 p-5 shadow-2xl sm:p-7">
          {/* Network Flow Graphic */}
          <div className="flex w-full flex-col items-center justify-between gap-4 rounded-2xl border border-white/5 bg-[#0a0e16] p-5 md:flex-row">
            {/* Box: Local Mac */}
            <div className="flex flex-col items-center p-4 rounded-xl bg-[#262a33] w-full md:w-60 text-center shadow-md border border-white/5">
              <Laptop className="w-8 h-8 text-[#7bd0ff] mb-2" />
              <span className="text-sm font-semibold text-[#F8FAFC]">
                macOS / Android 客户端
              </span>
              <span className="font-mono text-xs text-[#94A3B8] mt-1">
                本地存储 / Keystore
              </span>
              <span className="mt-2 px-2 py-0.5 rounded-full bg-[#10B981]/15 text-[#10B981] font-mono text-[10px] flex items-center gap-1">
                <Lock className="w-3 h-3" /> 本机隔离存储
              </span>
            </div>

            {/* Flow Arrows & Blocked Relay */}
            <div className="flex flex-col items-center gap-2 text-center my-2 md:my-0">
              <div className="flex items-center gap-2 text-[#10B981] font-mono text-xs font-semibold">
                <span>直接 HTTPS 签名请求</span>
                <ArrowRight className="w-4 h-4 animate-pulse" />
              </div>

              <div className="px-3 py-1 rounded-full bg-[#EF4444]/10 text-[#EF4444] font-mono text-xs flex items-center gap-1.5 border border-[#EF4444]/20">
                <Ban className="w-3.5 h-3.5" />
                <span>零云端中转</span>
              </div>

              {/* Handshake test button */}
              <button
                onClick={runHandshakeTest}
                disabled={testingHandshake}
                className="mt-1 text-[11px] font-mono text-[#7bd0ff] hover:underline flex items-center gap-1 cursor-pointer"
              >
                <Activity className={`w-3 h-3 ${testingHandshake ? 'animate-spin' : ''}`} />
                <span>{testingHandshake ? '正在探测链路...' : '测试本地直连握手'}</span>
              </button>

              {handshakeResult && (
                <div className="mt-1 text-[11px] font-mono text-[#10B981] flex items-center gap-1 bg-[#10B981]/10 px-2 py-0.5 rounded animate-fadeIn">
                  <CheckCircle2 className="w-3 h-3" />
                  <span>{handshakeResult}</span>
                </div>
              )}
            </div>

            {/* Box: Providers */}
            <div className="flex flex-col items-center p-4 rounded-xl bg-[#262a33] w-full md:w-60 text-center shadow-md border border-white/5">
              <Server className="w-8 h-8 text-[#38BDF8] mb-2" />
              <span className="text-sm font-semibold text-[#F8FAFC]">
                官方供应商 API
              </span>
              <span className="font-mono text-xs text-[#94A3B8] mt-1">
                直连供应商 API
              </span>
              <span className="mt-2 px-2 py-0.5 rounded-full bg-[#38BDF8]/15 text-[#38BDF8] font-mono text-[10px]">
                12 家供应商
              </span>
            </div>
          </div>

          {/* 4 Security Points Grid */}
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
            {/* 1: 本地密态存储 */}
            <div className="flex flex-col gap-1.5 rounded-2xl border border-white/5 bg-[#1c2028] p-4 transition-colors hover:border-white/10">
              <div className="w-9 h-9 rounded-lg bg-[#10B981]/15 text-[#10B981] flex items-center justify-center mb-1">
                <Key className="w-5 h-5" />
              </div>
              <h4 className="font-semibold text-base text-[#F8FAFC]">本地凭据存储</h4>
              <p className="text-xs sm:text-sm text-[#c1c6d7] leading-relaxed">
                macOS 本地存储；Android Keystore 加密并排除云备份。
              </p>
            </div>

            {/* 2: 零账号侵入 */}
            <div className="flex flex-col gap-1.5 rounded-2xl border border-white/5 bg-[#1c2028] p-4 transition-colors hover:border-white/10">
              <div className="w-9 h-9 rounded-lg bg-[#7bd0ff]/15 text-[#7bd0ff] flex items-center justify-center mb-1">
                <KeyRound className="w-5 h-5" />
              </div>
              <h4 className="font-semibold text-base text-[#F8FAFC]">局域网加密迁移</h4>
              <p className="text-xs sm:text-sm text-[#c1c6d7] leading-relaxed">
                一次性会话，二维码不含明文，用完即毁。
              </p>
            </div>

            {/* 3: 日志强制脱敏 */}
            <div className="flex flex-col gap-1.5 rounded-2xl border border-white/5 bg-[#1c2028] p-4 transition-colors hover:border-white/10">
              <div className="w-9 h-9 rounded-lg bg-[#c0c1ff]/15 text-[#c0c1ff] flex items-center justify-center mb-1">
                <EyeOff className="w-5 h-5" />
              </div>
              <h4 className="font-semibold text-base text-[#F8FAFC]">日志强制脱敏</h4>
              <p className="text-xs sm:text-sm text-[#c1c6d7] leading-relaxed">
                导出与 Issue 草稿自动隐藏密钥。
              </p>
            </div>

            {/* 4: 一键彻底清理 */}
            <div className="flex flex-col gap-1.5 rounded-2xl border border-white/5 bg-[#1c2028] p-4 transition-colors hover:border-white/10">
              <div className="w-9 h-9 rounded-lg bg-[#EF4444]/15 text-[#EF4444] flex items-center justify-center mb-1">
                <Trash2 className="w-5 h-5" />
              </div>
              <h4 className="font-semibold text-base text-[#F8FAFC]">按凭证清理</h4>
              <p className="text-xs sm:text-sm text-[#c1c6d7] leading-relaxed">
                删除凭证会清理密钥与缓存；卸载不会自动删除。
              </p>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
};
