import { ArrowRight, Building2, Headphones, Route } from 'lucide-react'
import { linkTo } from '../lib/navigation'

const shortcuts = [
  { page: 'editor', title: 'New brand', detail: 'Set up brand rules', icon: Building2,
    color: 'bg-indigo-50 text-indigo-600 dark:bg-indigo-500/20 dark:text-indigo-300' },
  { page: 'path-simulator', title: 'Simulate paths', detail: 'Compare auth paths', icon: Route,
    color: 'bg-violet-50 text-violet-600 dark:bg-violet-500/20 dark:text-violet-300' },
  { page: 'call', title: 'Test a call', detail: 'Verify a sample caller', icon: Headphones,
    color: 'bg-teal-50 text-teal-700 dark:bg-teal-500/20 dark:text-teal-300' },
] as const

// Two ribbons of sound, scaled to the banner without distorting the text.
function SoundWave() {
  return <svg aria-hidden="true" className="absolute right-0 top-0 h-full w-[65%] opacity-30 md:opacity-100"
    viewBox="0 0 740 210" preserveAspectRatio="none" fill="none">
    <defs>
      <linearGradient id="wave">
        <stop stopColor="#5081ff" stopOpacity="0"/>
        <stop offset=".27" stopColor="#518aff"/>
        <stop offset=".54" stopColor="#50efff"/>
        <stop offset=".76" stopColor="#779fff"/>
        <stop offset="1" stopColor="#a299ff"/>
      </linearGradient>
      <pattern id="specks" width="16" height="16" patternUnits="userSpaceOnUse">
        <circle cx="1" cy="1" r="0.8" fill="#baddff" opacity=".21"/>
      </pattern>
    </defs>
    <rect x="175" width="565" height="210" fill="url(#specks)"/>
    <g stroke="url(#wave)" strokeWidth=".85">
      {Array.from({ length: 42 }, (_, i) => <path key={i} opacity={0.88 - i * 0.015}
        d={'M0 134 C185 134 210 ' + (180 - i*2.9) + ' 323 ' + (99 + i*1.4)
          + ' S453 ' + (5 + i*6.5) + ' 560 ' + (95 + i*1.7)
          + ' S675 ' + (150 - i*4.5) + ' 800 ' + (27 + i*2.5)}/>)}
      {Array.from({ length: 32 }, (_, i) => <path key={42+i} opacity=".43"
        d={'M0 110 C195 93 234 ' + (60 + i*3.2) + ' 365 ' + (138 - i*1.3)
          + ' S510 ' + (185 - i*6.3) + ' 635 ' + (80 - i*1.7)
          + ' S730 ' + (68 + i*4) + ' 800 90'}/>)}
    </g>
  </svg>
}

export default function Welcome() {
  return <div className="space-y-5 mb-9">
    <section className="welcome relative overflow-hidden rounded-2xl py-9 px-6 sm:py-11 sm:px-10 text-white">
      <SoundWave/>
      <div className="relative">
        <h1 className="font-bold text-3xl sm:text-[2.2rem] leading-tight tracking-[-.035em]">Welcome to IVR Auth</h1>
        <p className="mt-3 text-[15px] sm:text-base leading-relaxed text-blue-100 max-w-[27rem] md:max-w-[48%] xl:max-w-[26rem]">
          Configure your brands and test how callers reach each authentication level.
        </p>
      </div>
    </section>
    <div className="grid md:grid-cols-3 gap-3 xl:gap-5">
      {shortcuts.map(({ page, title, detail, icon: Icon, color }) =>
        <a key={page} href={linkTo(page)} className="surface group flex items-center gap-3 xl:gap-4 px-4 py-4 xl:p-5 transition hover:border-indigo-300 hover:shadow-md">
          <div className={'rounded-xl grid place-items-center w-11 h-11 shrink-0 ' + color}><Icon size={22}/></div>
          <div>
            <h2 className="font-semibold tracking-tight">{title}</h2>
            <p className="mt-0.5 text-[13px] text-slate-500 dark:text-slate-400">{detail}</p>
          </div>
          <ArrowRight className="ml-auto shrink-0 text-slate-400 transition group-hover:translate-x-0.5 group-hover:text-indigo-600" size={17}/>
        </a>)}
    </div>
  </div>
}
