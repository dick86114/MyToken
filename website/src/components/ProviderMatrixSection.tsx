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
    <section id="providers" className="w-full py-16 lg:py-24 bg-[#0a0e16]/80 relative">
      <div className="max-w-[1200px] mx-auto px-4 sm:px-6">
        {/* Section Header */}
        <div className="flex flex-col md:flex-row md:items-end justify-between mb-10 gap-6">
          <div className="flex flex-col max-w-2xl">
            <span className="font-mono text-xs text-[#38BDF8] uppercase tracking-widest mb-2 font-semibold">
              Provider Matrix
            </span>
            <h2 className="font-headline-section text-[#F8FAFC] tracking-tight">
              八家供应商，一套用量语义
            </h2>
            <p className="font-body-large text-[#c1c6d7] mt-3">
              为每家供应商实现独立解析规则，再把套餐周期、额度窗口、余额与状态统一成同一套展示模型。
              菜单栏、弹窗、桌面小组件与 Android 端共享同一份事实。
            </p>
          </div>

          {/* Quick Search */}
          <div className="relative w-full md:w-64">
            <Search className="w-4 h-4 text-[#94A3B8] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
            <input
              type="text"
              placeholder="搜索指标或供应商..."
              value={searchTerm}
              onChange={(e) => setSearchTerm(e.target.value)}
              className="w-full pl-9 pr-3 py-2 rounded-xl bg-[#181c24] border border-white/10 text-xs sm:text-sm text-white placeholder-[#64748B] focus:outline-none focus:border-[#38bdf8]"
            />
          </div>
        </div>

        {/* Capability Matrix Table */}
        <div className="w-full overflow-x-auto rounded-2xl border border-white/[0.08] shadow-2xl bg-[#181c24]/90 backdrop-blur-md">
          <table className="w-full text-left min-w-[800px] border-collapse">
            <thead>
              <tr className="bg-[#262a33]/90 text-[#94A3B8] font-mono text-xs tracking-wider uppercase border-b border-white/[0.08]">
                <th className="py-4 px-6">供应商 (Provider)</th>
                <th className="py-4 px-6">凭证类型 (Credential)</th>
                <th className="py-4 px-6">监控维度 (Metrics Tracked)</th>
                <th className="py-4 px-6">专属能力与亮点 (Exclusive Features)</th>
                <th className="py-4 px-4 text-center">详情</th>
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
                      <td className="py-4 px-6">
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
                          <span className="font-semibold text-[#F8FAFC] text-base">
                            {row.provider}
                          </span>
                        </div>
                      </td>

                      {/* Credential Type Col */}
                      <td className="py-4 px-6 font-mono text-xs text-[#94A3B8]">
                        <span className="px-2 py-1 rounded bg-[#0a0e16] border border-white/5 inline-block">
                          {row.credential}
                        </span>
                      </td>

                      {/* Metrics Tracked Col */}
                      <td className="py-4 px-6 text-[#c1c6d7]">
                        <div className="flex flex-wrap gap-1.5 max-w-xs">
                          {row.metrics.map((m, idx) => (
                            <span
                              key={idx}
                              className="text-xs bg-white/[0.04] px-2 py-0.5 rounded text-[#dfe2ee]"
                            >
                              {m}
                            </span>
                          ))}
                        </div>
                      </td>

                      {/* Exclusive Features Col */}
                      <td className="py-4 px-6">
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
                      <td className="py-4 px-4 text-center">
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
                        <td colSpan={5} className="py-4 px-6">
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
      </div>
    </section>
  );
};
