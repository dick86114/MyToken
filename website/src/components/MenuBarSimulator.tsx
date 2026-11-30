import React, { useState, useEffect } from 'react';
import { useLatestDownloads } from '../hooks/useLatestDownloads';
import {
  RotateCw,
  Clock,
  Settings,
  Power,
  ChevronDown,
  ChevronUp,
  ExternalLink,
  Filter,
  LayoutList,
  Check,
} from 'lucide-react';

interface MenuBarSimulatorProps {
  onOpenSettings: () => void;
  onTriggerNotification: (title: string, body: string) => void;
}

type AccountCode = 'ROU' | 'GLM' | 'DS' | 'OC';
type Tone = 'normal' | 'warning' | 'critical';

interface DemoMetric {
  label: string;
  percent: number;
  used?: string;
  remaining?: string;
  reset: string;
  remainingTime?: string;
}

interface DemoAccount {
  id: string;
  code: AccountCode;
  name: string;
  provider: string;
  plan: string;
  logo: string;
  metrics?: DemoMetric[];
  columns?: 2 | 3;
  collapsible?: boolean;
  balance?: {
    amount: string;
    topUp: string;
    gift: string;
    status: string;
    models: number;
  };
  note?: string;
}

const ACCOUNTS: DemoAccount[] = [
  {
    id: 'rou-a',
    code: 'ROU',
    name: '示例账户 A',
    provider: 'Routin',
    plan: 'Pro（演示）',
    logo: '/providers/routin.png',
    columns: 2,
    metrics: [
      {
        label: '5 小时',
        percent: 32,
        used: '32 / 100',
        remaining: '68',
        reset: '重置 03:54',
        remainingTime: '剩余 2 小时 21 分钟',
      },
      {
        label: '周',
        percent: 61,
        used: '61 / 100',
        remaining: '39',
        reset: '重置 12-04 03:42',
        remainingTime: '剩余 3 天 2 小时 9 分钟',
      },
    ],
  },
  {
    id: 'glm-b',
    code: 'GLM',
    name: '示例账户 B',
    provider: 'GLM',
    plan: 'Coding Plan（演示）',
    logo: '/providers/glm.png',
    columns: 2,
    collapsible: true,
    metrics: [
      {
        label: '5 小时用量',
        percent: 46,
        reset: '重置 03:54',
        remainingTime: '剩余 2 小时 21 分钟',
      },
      {
        label: '本周用量',
        percent: 28,
        reset: '重置 12-04 03:42',
        remainingTime: '剩余 3 天 2 小时 9 分钟',
      },
      {
        label: 'MCP 调用量',
        percent: 21,
        reset: '重置 12-04 03:42',
        remainingTime: '剩余 3 天 2 小时 9 分钟',
      },
    ],
  },
  {
    id: 'ds-c',
    code: 'DS',
    name: '示例账户 C',
    provider: 'DeepSeek',
    plan: 'API 余额（演示）· CNY',
    logo: '/providers/deepseek.png',
    balance: {
      amount: '¥36.80',
      topUp: '¥30.00',
      gift: '¥6.80',
      status: '可用',
      models: 2,
    },
  },
  {
    id: 'oc-d',
    code: 'OC',
    name: '示例账户 D',
    provider: 'OpenCode',
    plan: 'Go（演示）· 自动续费',
    logo: '/providers/opencode.png',
    columns: 3,
    metrics: [
      { label: '5 小时', percent: 18, used: '18 / 100', remaining: '82', reset: '重置 03:54' },
      { label: '周', percent: 47, used: '47 / 100', remaining: '53', reset: '重置 12-04 03:42' },
      { label: '月', percent: 63, used: '63 / 100', remaining: '37', reset: '重置 12-23 06:30' },
    ],
    note: '续费 12/23 · 当前未取消',
  },
];

const toneOf = (percent: number): Tone =>
  percent >= 95 ? 'critical' : percent >= 80 ? 'warning' : 'normal';

const toneColor = (tone: Tone): string =>
  tone === 'critical' ? '#d9534f' : tone === 'warning' ? '#d99a2b' : '#2f6fed';

const glassStyle: React.CSSProperties = {
  backgroundImage: [
    'repeating-linear-gradient(115deg, rgba(255,255,255,0.58) 0 9px, rgba(255,255,255,0) 9px 58px)',
    'radial-gradient(ellipse at 12% 8%, rgba(150,200,255,0.95), transparent 46%)',
    'linear-gradient(125deg, #ffd6e5 0%, #ffe9a6 34%, #c9f4dc 68%, #c6e5ff 100%)',
  ].join(','),
};

const nowTime = () => {
  const now = new Date();
  return `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
};

const SegmentBar: React.FC<{ percent: number; tone: Tone }> = ({ percent, tone }) => {
  const lit = Math.round((Math.min(Math.max(percent, 0), 100) / 100) * 12);
  return (
    <div className="flex h-[5px] gap-[2px]" aria-hidden="true">
      {Array.from({ length: 12 }).map((_, index) => (
        <span
          key={index}
          className="flex-1 rounded-[1px]"
          style={{ backgroundColor: index < lit ? toneColor(tone) : '#dbe6f7' }}
        />
      ))}
    </div>
  );
};

const FocusRing: React.FC<{ percent: number; tone: Tone; size?: number }> = ({
  percent,
  tone,
  size = 36,
}) => {
  const lit = Math.round((Math.min(Math.max(percent, 0), 100) / 100) * 12);
  return (
    <div className="relative shrink-0" style={{ width: size, height: size }} aria-hidden="true">
      <svg viewBox="0 0 40 40" width={size} height={size}>
        {Array.from({ length: 12 }).map((_, index) => (
          <rect
            key={index}
            x="19.1"
            y="3.4"
            width="1.8"
            height="6.4"
            rx="0.9"
            fill={index < lit ? toneColor(tone) : '#dbe6f7'}
            transform={`rotate(${index * 30} 20 20)`}
          />
        ))}
      </svg>
      <div className="absolute inset-0 flex items-baseline justify-center">
        <span className="font-mono text-[10px] font-bold text-[#111827]">
          {Math.round(percent)}
        </span>
        <span className="font-mono text-[7px] font-semibold text-[#6b7280]">%</span>
      </div>
    </div>
  );
};

const IconButton: React.FC<{
  title: string;
  active?: boolean;
  onClick: () => void;
  children: React.ReactNode;
}> = ({ title, active = false, onClick, children }) => (
  <button
    type="button"
    title={title}
    onClick={onClick}
    className={`flex h-7 w-7 items-center justify-center rounded-full border transition-colors cursor-pointer ${
      active
        ? 'border-black/20 bg-[#111827] text-white'
        : 'border-black/5 bg-white/60 text-[#4b5563] hover:bg-white hover:text-[#111827]'
    }`}
  >
    {children}
  </button>
);

const CardActions: React.FC<{
  name: string;
  onOpen: () => void;
  onRefresh: () => void;
  refreshing: boolean;
}> = ({ name, onOpen, onRefresh, refreshing }) => (
  <div className="flex items-center gap-1">
    <button
      type="button"
      title={`刷新 ${name}`}
      onClick={(event) => {
        event.stopPropagation();
        onRefresh();
      }}
      disabled={refreshing}
      className="flex h-6 w-6 items-center justify-center rounded-full border border-black/5 bg-white/60 text-[#6b7280] transition-colors hover:bg-white hover:text-[#111827] disabled:opacity-40 cursor-pointer"
    >
      <RotateCw className={`h-3 w-3 ${refreshing ? 'animate-spin text-[#2f6fed]' : ''}`} />
    </button>
    <button
      type="button"
      title={`打开 ${name} 控制台`}
      onClick={(event) => {
        event.stopPropagation();
        onOpen();
      }}
      className="flex h-6 w-6 items-center justify-center rounded-full border border-black/5 bg-white/60 text-[#6b7280] transition-colors hover:bg-white hover:text-[#111827] cursor-pointer"
    >
      <ExternalLink className="h-3 w-3" />
    </button>
  </div>
);

const AccountCard: React.FC<{
  account: DemoAccount;
  density: 'full' | 'compact';
  selected: boolean;
  refreshing: boolean;
  onSelect: () => void;
  onOpen: () => void;
  onRefresh: () => void;
}> = ({ account, density, selected, refreshing, onSelect, onOpen, onRefresh }) => {
  const [expanded, setExpanded] = useState(true);
  const metrics = account.metrics ?? [];
  const columns = account.columns ?? 2;

  return (
    <div
      onClick={onSelect}
      className={`rounded-[14px] border bg-white/90 p-3 shadow-[0_1px_3px_rgba(15,23,42,0.06)] backdrop-blur-sm transition-all cursor-pointer ${
        selected ? 'border-[#2f6fed]/45 ring-1 ring-[#2f6fed]/20' : 'border-black/[0.06] hover:border-black/10'
      }`}
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          <div className="h-7 w-7 shrink-0 overflow-hidden rounded-[9px] border border-black/[0.06] bg-white">
            <img src={account.logo} alt="" className="h-full w-full object-contain" />
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <span className="truncate text-[12px] font-semibold leading-none text-[#111827]">
                {account.name}
              </span>
              <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-[#22a06b]" />
            </div>
            <div className="mt-0.5 truncate text-[9.5px] font-medium text-[#6b7280]">
              {account.provider} · {account.plan}
            </div>
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-0.5">
          {account.collapsible && (
            <button
              type="button"
              title={expanded ? '收起用量' : '展开用量'}
              onClick={(event) => {
                event.stopPropagation();
                setExpanded(!expanded);
              }}
              className="flex h-6 w-6 items-center justify-center rounded-full text-[#9ca3af] transition-colors hover:bg-white hover:text-[#111827] cursor-pointer"
            >
              {expanded ? <ChevronUp className="h-3 w-3" /> : <ChevronDown className="h-3 w-3" />}
            </button>
          )}
          <CardActions
            name={account.name}
            onOpen={onOpen}
            onRefresh={onRefresh}
            refreshing={refreshing}
          />
        </div>
      </div>

      {account.balance && (
        <div className="mt-2.5">
          <div className="grid grid-cols-3 gap-2">
            {[
              { label: '余额', value: account.balance.amount },
              { label: '充值', value: account.balance.topUp },
              { label: '赠金', value: account.balance.gift },
            ].map((item) => (
              <div key={item.label}>
                <div className="text-[9px] font-medium text-[#6b7280]">{item.label}</div>
                <div className="mt-0.5 font-mono text-[15px] font-bold leading-none text-[#2563eb]">
                  {item.value}
                </div>
              </div>
            ))}
          </div>

          <div className="mt-2 text-[9px] font-medium text-[#6b7280]">账户</div>
          <div className="mt-1 grid grid-cols-2 gap-2 border-t border-black/[0.06] pt-1.5">
            <div>
              <div className="text-[9px] text-[#6b7280]">账户状态</div>
              <div className="mt-0.5 flex items-center gap-1 text-[9.5px] font-semibold text-[#1f8f61]">
                <span className="h-1.5 w-1.5 rounded-full bg-[#22a06b]" />
                {account.balance.status}
              </div>
            </div>
            <div>
              <div className="text-[9px] text-[#6b7280]">可用模型</div>
              <div className="mt-0.5 text-[9.5px] font-semibold text-[#111827]">
                {account.balance.models} 个
              </div>
            </div>
          </div>
        </div>
      )}

      {!account.balance && metrics.length > 0 && expanded && density === 'full' && (
        <div className={`mt-2.5 grid gap-x-3 gap-y-2.5 ${columns === 3 ? 'grid-cols-3' : 'grid-cols-2'}`}>
          {metrics.map((metric, index) => {
            const tone = toneOf(metric.percent);
            const spans = columns === 2 && index === 2;
            return (
              <div key={metric.label} className={spans ? 'col-span-2' : ''}>
                <div className="flex items-baseline justify-between gap-2">
                  <span className="truncate text-[9.5px] font-medium text-[#6b7280]">
                    {metric.label}
                  </span>
                  <span className="font-mono text-[11px] font-bold text-[#111827]">
                    {metric.percent}%
                  </span>
                </div>
                <div className="mt-1">
                  <SegmentBar percent={metric.percent} tone={tone} />
                </div>
                <div className="mt-1 space-y-0.5 text-[8.5px] leading-[1.35] text-[#6b7280]">
                  {metric.used && <div>已用 {metric.used}</div>}
                  {metric.remaining && <div>剩余 {metric.remaining}</div>}
                  <div>{metric.reset}</div>
                  {metric.remainingTime && <div>{metric.remainingTime}</div>}
                </div>
              </div>
            );
          })}
        </div>
      )}

      {!account.balance && metrics.length > 0 && expanded && density === 'compact' && (
        <div className={`mt-2.5 grid gap-2 ${columns === 3 ? 'grid-cols-3' : 'grid-cols-2'}`}>
          {metrics.map((metric, index) => {
            const tone = toneOf(metric.percent);
            const spans = columns === 2 && index === 2;
            return (
              <div
                key={metric.label}
                className={`flex items-center gap-2 ${spans ? 'col-span-2' : ''}`}
              >
                <FocusRing percent={metric.percent} tone={tone} />
                <div className="min-w-0">
                  <div className="truncate text-[9.5px] font-medium text-[#374151]">
                    {metric.label}
                  </div>
                  <div className="mt-0.5 truncate font-mono text-[8.5px] text-[#9ca3af]">
                    {metric.reset}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}

      {account.note && expanded && (
        <div className="mt-1.5 font-mono text-[8.5px] text-[#9ca3af]">{account.note}</div>
      )}
    </div>
  );
};

export const MenuBarSimulator: React.FC<MenuBarSimulatorProps> = ({
  onOpenSettings,
  onTriggerNotification,
}) => {
  const { macos } = useLatestDownloads();
  const [activeFilter, setActiveFilter] = useState<string>('ALL');
  const [filterOpen, setFilterOpen] = useState(false);
  const [selectedAccountId, setSelectedAccountId] = useState<string | null>(null);
  const [density, setDensity] = useState<'full' | 'compact'>('full');
  const [isRefreshing, setIsRefreshing] = useState(false);
  const [currentTime, setCurrentTime] = useState(nowTime);
  const [powerActive, setPowerActive] = useState(true);

  useEffect(() => {
    const interval = setInterval(() => setCurrentTime(nowTime()), 15000);
    return () => clearInterval(interval);
  }, []);

  const handleRefresh = () => {
    if (isRefreshing) return;
    setIsRefreshing(true);
    setTimeout(() => {
      setIsRefreshing(false);
      setCurrentTime(nowTime());
      onTriggerNotification('用量已刷新', '4 个演示账户的用量快照已更新。');
    }, 800);
  };

  const displayVersion = macos.version === '最新版' ? 'v6.3.2' : macos.version;
  const filteredAccounts = ACCOUNTS.filter(
    (account) => activeFilter === 'ALL' || account.code === activeFilter
  );

  const filterOptions: Array<{ label: string; code: string }> = [
    { label: '全部账户', code: 'ALL' },
    { label: 'Routin', code: 'ROU' },
    { label: 'GLM', code: 'GLM' },
    { label: 'DeepSeek', code: 'DS' },
    { label: 'OpenCode', code: 'OC' },
  ];
  const activeFilterLabel =
    filterOptions.find((option) => option.code === activeFilter)?.label ?? '全部账户';

  return (
    <div className="relative flex w-full max-w-4xl flex-col items-center">
      <div className="pointer-events-none absolute inset-0 -z-10 rounded-full bg-[#438fff]/10 blur-3xl" />

      {/* macOS 菜单栏：统一模板色的多指标 */}
      <div
        id="macos-menubar"
        className="flex h-10 w-full select-none items-center justify-between rounded-t-2xl border-x border-t border-white/[0.1] bg-[#090b10]/95 px-3 text-xs shadow-2xl backdrop-blur-2xl sm:px-5"
      >
        <div className="flex items-center gap-3 text-[#8f96a3] sm:gap-4">
          <span className="font-semibold tracking-tight text-white">MyToken</span>
          <span className="hidden cursor-default transition-colors hover:text-white sm:inline">文件</span>
          <span
            onClick={onOpenSettings}
            className="hidden cursor-pointer transition-colors hover:text-white sm:inline"
          >
            偏好设置
          </span>
          <span className="hidden cursor-default transition-colors hover:text-white md:inline">窗口</span>
          <span className="hidden cursor-default transition-colors hover:text-white md:inline">帮助</span>
        </div>

        <div className="flex items-center gap-2 sm:gap-3">
          <div
            id="menubar-status-items"
            title="MyToken 菜单栏指标（模板色）"
            className="flex cursor-pointer items-center gap-2"
            onClick={() => {
              setActiveFilter('ALL');
              setFilterOpen(false);
            }}
          >
            {[
              { code: 'ROU', percent: 32, text: null },
              { code: 'GLM', percent: 46, text: null },
              { code: 'DS', percent: null, text: '¥36.8' },
              { code: 'OC', percent: 47, text: null },
            ].map((item) => (
              <div key={item.code} className="flex items-center gap-1">
                <div className="flex flex-col text-center font-mono text-[6.5px] font-extrabold leading-[7px] tracking-tighter text-white/70">
                  {item.code.split('').map((character) => (
                    <span key={character}>{character}</span>
                  ))}
                </div>
                {item.text ? (
                  <span className="font-mono text-[9px] font-semibold text-white/85">{item.text}</span>
                ) : (
                  <div className="relative flex h-4 w-[4px] flex-col justify-end overflow-hidden rounded-full bg-white/15">
                    <div
                      className="w-full rounded-full bg-white/75"
                      style={{ height: `${item.percent}%` }}
                    />
                  </div>
                )}
              </div>
            ))}
          </div>

          <div className="hidden items-center gap-2 text-[#94a3b8] sm:flex">
            <Clock className="h-3.5 w-3.5" />
            <span className="ml-1 font-mono text-xs text-white">{currentTime}</span>
          </div>
        </div>
      </div>

      {/* 液态玻璃弹窗主体 */}
      <div
        id="macos-popover-window"
        className="relative -mt-1 w-full max-w-[500px] overflow-hidden rounded-[22px] border border-white/45 shadow-[0_28px_70px_rgba(0,0,0,0.55)]"
      >
        <div className="absolute -inset-6" style={glassStyle} />
        <div className="absolute inset-0 bg-white/10 backdrop-blur-[1.5px]" />
        <div className="absolute inset-0 rounded-[22px] ring-1 ring-inset ring-white/45" />

        <div className="relative flex flex-col gap-2 p-3 text-left">
          {/* 当前弹窗头部：品牌栏 + 账户摘要，无「账户用量」标题 */}
          <div className="flex items-center justify-between">
            <div className="flex min-w-0 items-center gap-2">
              <div className="flex h-8 w-8 shrink-0 items-center justify-center overflow-hidden rounded-full border border-white/60 bg-white/35 shadow-sm backdrop-blur-sm">
                <img src="/providers/brand-popover-dark.png" alt="MyToken" className="h-5 w-5 object-contain" />
              </div>
              <span className="whitespace-nowrap text-[13px] font-semibold text-[#111827]">MyToken</span>
              <span className="whitespace-nowrap rounded-full border border-black/5 bg-white/55 px-2 py-0.5 font-mono text-[9.5px] text-[#374151]">
                {displayVersion}
              </span>
            </div>

            <div className="flex shrink-0 items-center gap-1.5">
              <IconButton
                title={density === 'full' ? '切换到紧凑密度' : '切换到完整密度'}
                active={density === 'compact'}
                onClick={() => setDensity(density === 'full' ? 'compact' : 'full')}
              >
                <LayoutList className="h-3.5 w-3.5" />
              </IconButton>
              <IconButton
                title="筛选账户"
                active={filterOpen || activeFilter !== 'ALL'}
                onClick={() => setFilterOpen(!filterOpen)}
              >
                <Filter className="h-3.5 w-3.5" />
              </IconButton>
              <IconButton title="打开设置" onClick={onOpenSettings}>
                <Settings className="h-3.5 w-3.5" />
              </IconButton>
            </div>
          </div>

          <div className="flex items-center justify-between">
            <div className="flex items-center gap-1.5 text-[10.5px] font-medium text-[#6b7280]">
              <span className="h-1.5 w-1.5 rounded-full bg-[#22a06b]" />
              <span className="text-[#374151]">{ACCOUNTS.length} 个账户</span>
              <span>· {currentTime} 同步</span>
            </div>

            <div className="relative">
              <button
                type="button"
                onClick={() => setFilterOpen(!filterOpen)}
                className="flex items-center gap-1 rounded-[8px] border border-black/5 bg-white/55 px-2 py-1 text-[10px] font-medium text-[#374151] transition-colors hover:bg-white cursor-pointer"
              >
                <Filter className="h-3 w-3 text-[#6b7280]" />
                {activeFilter === 'ALL' ? '全部' : activeFilterLabel}
                <ChevronDown className="h-3 w-3 text-[#6b7280]" />
              </button>

              {filterOpen && (
                <div className="absolute right-0 top-full z-30 mt-1 w-36 rounded-xl border border-black/10 bg-white/95 p-1 shadow-[0_12px_30px_rgba(15,23,42,0.18)] backdrop-blur-md">
                  {filterOptions.map((option) => (
                    <button
                      key={option.code}
                      type="button"
                      onClick={() => {
                        setActiveFilter(option.code);
                        setFilterOpen(false);
                      }}
                      className={`flex w-full items-center justify-between rounded-lg px-2 py-1.5 text-left text-[10px] transition-colors cursor-pointer ${
                        activeFilter === option.code
                          ? 'bg-[#2f6fed]/10 font-semibold text-[#1d4ed8]'
                          : 'text-[#4b5563] hover:bg-black/[0.04]'
                      }`}
                    >
                      {option.label}
                      {activeFilter === option.code && <Check className="h-3 w-3" />}
                    </button>
                  ))}
                </div>
              )}
            </div>
          </div>

          <div className="custom-scroll flex max-h-[520px] flex-col gap-2 overflow-y-auto pr-0.5">
            {filteredAccounts.map((account) => (
              <AccountCard
                key={account.id}
                account={account}
                density={density}
                selected={selectedAccountId === account.id}
                refreshing={isRefreshing}
                onSelect={() =>
                  setSelectedAccountId(selectedAccountId === account.id ? null : account.id)
                }
                onOpen={() =>
                  onTriggerNotification(
                    `${account.name} 控制台`,
                    '演示环境：实际应用会打开对应供应商的用量或账单页面。'
                  )
                }
                onRefresh={handleRefresh}
              />
            ))}
            {filteredAccounts.length === 0 && (
              <div className="rounded-[12px] border border-black/5 bg-white/60 px-3 py-6 text-center text-[11px] text-[#6b7280]">
                演示中暂无该供应商账户
              </div>
            )}
          </div>

          <div className="flex items-center justify-between px-1 pb-0.5 pt-0.5">
            <div className="flex items-center gap-1.5 font-mono text-[10px] text-[#6b7280]">
              <span className="h-1.5 w-1.5 rounded-full bg-[#22a06b]" />
              今天 {currentTime} 已同步
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={handleRefresh}
                disabled={isRefreshing}
                title="刷新全部"
                className="flex h-7 w-7 items-center justify-center rounded-full text-[#4b5563] transition-colors hover:bg-white/60 cursor-pointer disabled:opacity-40"
              >
                <RotateCw className={`h-3.5 w-3.5 ${isRefreshing ? 'animate-spin text-[#2f6fed]' : ''}`} />
              </button>
              <span className="h-4 w-px bg-black/10" />
              <button
                type="button"
                onClick={() => {
                  setPowerActive(!powerActive);
                  onTriggerNotification(
                    powerActive ? 'MyToken 监控已暂停' : 'MyToken 监控已唤醒',
                    powerActive ? '菜单栏与后台静默轮询已挂起。' : '正在恢复菜单栏指标与本机凭证连接。'
                  );
                }}
                title={powerActive ? '暂停监控' : '唤醒监控'}
                className={`flex h-7 w-7 items-center justify-center rounded-full transition-colors hover:bg-white/60 cursor-pointer ${
                  powerActive ? 'text-[#4b5563]' : 'text-[#d9534f]'
                }`}
              >
                <Power className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
