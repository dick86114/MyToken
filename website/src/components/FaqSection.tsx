import React, { useState } from 'react';
import { FAQS } from '../data/mockData';
import { HelpCircle, ChevronDown, ChevronUp } from 'lucide-react';

export const FaqSection: React.FC = () => {
  // 默认展开全部问题，仍可逐项折叠。
  const [openMap, setOpenMap] = useState<Record<string, boolean>>(() =>
    Object.fromEntries(FAQS.map((faq) => [faq.id, true]))
  );

  const toggleFaq = (id: string) => {
    setOpenMap((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  return (
    <section id="faq" className="relative w-full py-14 lg:py-20">
      <div className="mx-auto max-w-[1200px] px-4 sm:px-6">
        {/* Section Header */}
        <div className="mb-8 flex max-w-2xl flex-col">
          <span className="mb-2 font-mono text-xs font-semibold uppercase tracking-widest text-[#7bd0ff]">
            FAQ
          </span>
          <h2 className="font-headline-section tracking-tight text-[#F8FAFC]">常见问题</h2>
          <p className="mt-2 font-body-base text-[#c1c6d7]">
            本地运行、主题与 Android 的简短解答。
          </p>
        </div>

        {/* Accordion Grid */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4 sm:gap-6">
          {FAQS.map((faq) => {
            const isOpen = !!openMap[faq.id];

            return (
              <div
                key={faq.id}
                id={faq.id}
                className={`p-6 rounded-2xl bg-[#181c24]/90 border border-white/[0.06] shadow-sm flex flex-col gap-3 transition-all ${
                  faq.isWide ? 'md:col-span-2' : ''
                }`}
              >
                {/* Header Question */}
                <button
                  onClick={() => toggleFaq(faq.id)}
                  className="w-full flex items-start justify-between text-left gap-3 cursor-pointer group"
                >
                  <div className="flex items-center gap-2 text-[#abc7ff]">
                    <HelpCircle className="w-5 h-5 shrink-0 text-[#abc7ff] group-hover:scale-110 transition-transform" />
                    <h3 className="font-semibold text-base sm:text-lg text-[#F8FAFC] group-hover:text-[#abc7ff] transition-colors">
                      {faq.question}
                    </h3>
                  </div>

                  <span className="p-1 rounded-md text-[#94A3B8] group-hover:text-white transition-colors">
                    {isOpen ? (
                      <ChevronUp className="w-4 h-4" />
                    ) : (
                      <ChevronDown className="w-4 h-4" />
                    )}
                  </span>
                </button>

                {/* Body Answer */}
                {isOpen && (
                  <p className="text-sm sm:text-base text-[#c1c6d7] leading-relaxed pl-7 animate-fadeIn">
                    {faq.answer}
                  </p>
                )}
              </div>
            );
          })}
        </div>
      </div>
    </section>
  );
};
