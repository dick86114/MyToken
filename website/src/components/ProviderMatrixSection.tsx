import React, { useState } from 'react';
import { MATRIX_DATA } from '../data/mockData';
import { MatrixRow } from '../types';
import {
  Search,
  ExternalLink,
  ChevronDown,
  ChevronUp,
  Terminal,
} from 'lucide-react';

export const ProviderMatrixSection: React.FC = () => {
  const [searchTerm, setSearchTerm] = useState('');
  const [expandedRow, setExpandedRow] = useState<string | null>(null);

  const filteredData = MATRIX_DATA.filter(
    (item) =>
      item.provider.toLowerCase().includes(searchTerm.toLowerCase()) ||
      item.code.toLowerCase().includes(searchTerm.toLowerCase()) ||
      item.metrics.some((m) => m.toLowerCase().includes(searchTerm.toLowerCase())) ||
      item.exclusiveFeatures.some((f) => f.toLowerCase().includes(searchTerm.toLowerCase()))
  );

  return (
    <section id="providers" className="relative w-full bg-[#0a0e16]/80 py-14 lg:py-20">
      <div className="mx-auto max-w-[1200px] px-4 sm:px-6">
        {/* Section Header */}
        <div className="mb-8 flex flex-col justify-between gap-5 md:flex-row md:items-end">
          <div className="flex max-w-2xl flex-col">
            <span className="mb-2 font-mono text-xs font-semibold uppercase tracking-widest text-[#38BDF8]">
              Providers
            </span>
            <h2 className="font-headline-section tracking-tight text-[#F8FAFC]">
              12 家供应商，一套用量语义
            </h2>
            <p className="mt-2 font-body-base text-[#c1c6d7]">
              套餐周期、额度、余额与状态统一展示，桌面与 Android 共用同一套指标。
            </p>
          </div>

          {/* Quick Search */}
          <div className="relative w-full md:w-64">
            <Search className="w-4 h-4 text-[#94A3B8] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
            <input
              type="text"
              placeholder="搜索供应商或指标"
              value={searchTerm}
              onChange={(e) => setSearchTerm(e.target.value)}
              className="w-full pl-9 pr-3 py-2 rounded-xl bg-[#181c24] border border-white/10 text-xs sm:text-sm text-white placeholder-[#64748B] focus:outline-none focus:border-[#38bdf8]"
            />
          </div>
        </div>

        {/* Capability Matrix Table（桌面） */}
        <div className="hidden w-full overflow-x-auto rounded-2xl border border-white/[0.08] bg-[#181c24]/90 shadow-2xl backdrop-blur-md md:block">
          <table className="w-full min-w-[800px] border-collapse text-left">
            <thead>
              <tr className="bg-[#262a33]/90 text-[#94A3B8] font-mono text-xs tracking-wider uppercase border-b border-white/[0.08]">
                <th className="px-5 py-3">供应商</th>
                <th className="px-5 py-3">凭证</th>
                <th className="px-5 py-3">指标</th>
                <th className="px-5 py-3">亮点</th>
                <th className="px-4 py-3 text-center">详情</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06] text-sm text-[#dfe2ee]">
              {filteredData.map((row) => {
                const isExpanded = expandedRow === row.code;

                return (
                  <React.Fragment key={row.code}>
                    <tr
                      onClick={() => setExpandedRow(isExpanded ? null : row.code)}
                      className={`hover:bg-[#1c2028] transition-colors cursor-pointer ${
                        isExpanded ? 'bg-[#1c2028]' : ''
                      }`}
                    >
                      {/* Provider Col */}
                      <td className="px-5 py-3.5">
                        <div className="flex items-center gap-2.5">
                          <span
                            className="px-2 py-0.5 rounded font-mono text-xs font-bold"
                            style={{
                              backgroundColor: `${row.color}18`,
                              color: row.color,
                            }}
                          >
                            {row.code}
                          </span>
                          <span className="text-sm font-semibold text-[#F8FAFC]">
                            {row.provider}
                          </span>
                        </div>
                      </td>

                      {/* Credential Type Col */}
                      <td className="px-5 py-3.5 font-mono text-xs text-[#94A3B8]">
                        <span className="px-2 py-1 rounded bg-[#0a0e16] border border-white/5 inline-block">
                          {row.credential}
                        </span>
                      </td>

                      {/* Metrics Tracked Col */}
                      <td className="px-5 py-3.5 text-[#c1c6d7]">
                        <div className="flex flex-wrap gap-1.5 max-w-xs">
                          {row.metrics.map((m, idx) => (
                            <span
                              key={idx}
                              className="rounded bg-white/[0.04] px-1.5 py-0.5 text-[11px] text-[#dfe2ee]"
                            >
                              {m}
                            </span>
                          ))}
                        </div>
                      </td>

                      {/* Exclusive Features Col */}
                      <td className="px-5 py-3.5">
                        <div className="flex flex-col gap-1 max-w-sm">
                          {row.exclusiveFeatures.map((feat, idx) => (
                            <div key={idx} className="flex items-start gap-1.5 text-xs text-[#c1c6d7]">
                              <span
                                className="w-1.5 h-1.5 rounded-full mt-1.5 shrink-0"
                                style={{ backgroundColor: row.color }}
                              />
                              <span
                                className={
                                  feat.includes('免存密码') ||
                                  feat.includes('真实健康度') ||
                                  feat.includes('专项周期') ||
                                  feat.includes('多 Region') ||
                                  feat.includes('广泛兼容')
                                    ? 'text-[#F8FAFC] font-medium'
                                    : ''
                                }
                              >
                                {feat}
                              </span>
                            </div>
                          ))}
                        </div>
                      </td>

                      {/* Toggle Expander */}
                      <td className="px-4 py-3.5 text-center">
                        <button
                          className="p-1.5 rounded-lg hover:bg-white/10 text-[#94A3B8] transition-colors"
                          title="查看 API 端点与直连范例"
                        >
                          {isExpanded ? (
                            <ChevronUp className="w-4 h-4 text-[#abc7ff]" />
                          ) : (
                            <ChevronDown className="w-4 h-4" />
                          )}
                        </button>
                      </td>
                    </tr>

                    {/* Expanded Detail Panel */}
                    {isExpanded && (
                      <tr className="bg-[#10141e] border-b border-white/[0.06]">
                        <td colSpan={5} className="px-5 py-3.5">
                          <div className="p-4 rounded-xl bg-[#0a0e16] border border-white/5 flex flex-col md:flex-row items-start md:items-center justify-between gap-4">
                            <div className="flex flex-col gap-1">
                              <div className="flex items-center gap-2">
                                <Terminal className="w-4 h-4 text-[#38BDF8]" />
                                <span className="font-mono text-xs text-[#F8FAFC] font-semibold">
                                  凭证填写示例（字段由供应商动态生成）:
                                </span>
                              </div>
                              <div className="font-mono text-xs text-[#94A3B8] break-all bg-[#1c2028] px-3 py-1.5 rounded-lg border border-white/5">
                                {row.credentialFormat}
                              </div>
                              <span className="text-[11px] text-[#64748B]">
                                支持 Bearer Token、独立 API Key、AccessKey ID / SecretAccessKey 三种形态；
                                请求只发往你配置的供应商接口。
                              </span>
                            </div>

                            <div className="flex items-center gap-3 shrink-0">
                              <a
                                href={row.officialDocUrl}
                                target="_blank"
                                rel="noopener noreferrer"
                                className="flex items-center gap-1 px-3 py-1.5 rounded-lg bg-[#262a33] hover:bg-[#353942] text-xs text-[#7bd0ff] transition-colors border border-white/5"
                              >
                                <span>官方控制台</span>
                                <ExternalLink className="w-3 h-3" />
                              </a>
                            </div>
                          </div>
                        </td>
                      </tr>
                    )}
                  </React.Fragment>
                );
              })}
            </tbody>
          </table>
        </div>

        {/* 供应商卡片（手机） */}
        <div className="mt-3 space-y-3 md:hidden">
          {filteredData.map((row) => {
            const isExpanded = expandedRow === row.code;
            return (
              <div
                key={row.code}
                className="rounded-2xl border border-white/[0.08] bg-[#181c24]/90 p-4 shadow-md"
              >
                <button
                  onClick={() => setExpandedRow(isExpanded ? null : row.code)}
                  className="flex w-full items-center justify-between gap-3 text-left cursor-pointer"
                >
                  <div className="flex items-center gap-2.5">
                    <span
                      className="rounded px-2 py-0.5 font-mono text-[11px] font-bold"
                      style={{ backgroundColor: `${row.color}18`, color: row.color }}
                    >
                      {row.code}
                    </span>
                    <span className="text-sm font-semibold text-[#F8FAFC]">{row.provider}</span>
                  </div>
                  {isExpanded ? (
                    <ChevronUp className="h-4 w-4 text-[#abc7ff]" />
                  ) : (
                    <ChevronDown className="h-4 w-4 text-[#94A3B8]" />
                  )}
                </button>

                <div className="mt-2.5 grid grid-cols-2 gap-3 text-[11px]">
                  <div>
                    <div className="text-[#64748B]">凭证</div>
                    <div className="mt-0.5 font-mono text-[#dfe2ee]">{row.credential}</div>
                  </div>
                  <div>
                    <div className="text-[#64748B]">指标</div>
                    <div className="mt-1 flex flex-wrap gap-1">
                      {row.metrics.map((metric) => (
                        <span key={metric} className="rounded bg-white/[0.04] px-1.5 py-0.5 text-[10px] text-[#dfe2ee]">
                          {metric}
                        </span>
                      ))}
                    </div>
                  </div>
                </div>

                <div className="mt-2 flex flex-wrap gap-1.5">
                  {row.exclusiveFeatures.map((feature) => (
                    <span key={feature} className="rounded bg-white/[0.04] px-1.5 py-0.5 text-[10px] text-[#c1c6d7]">
                      {feature}
                    </span>
                  ))}
                </div>

                {isExpanded && (
                  <div className="mt-3 rounded-xl border border-white/5 bg-[#0a0e16] p-3">
                    <div className="text-[10px] text-[#64748B]">凭证示例</div>
                    <div className="mt-1 break-all font-mono text-[10px] text-[#94A3B8]">
                      {row.credentialFormat}
                    </div>
                    <a
                      href={row.officialDocUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="mt-2 inline-flex items-center gap-1 text-[11px] text-[#7bd0ff]"
                    >
                      <span>官方控制台</span>
                      <ExternalLink className="h-3 w-3" />
                    </a>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      </div>
    </section>
  );
};
