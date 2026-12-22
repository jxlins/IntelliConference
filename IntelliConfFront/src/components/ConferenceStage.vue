<template>
  <svg viewBox="0 0 600 300" preserveAspectRatio="xMaxYMax meet" aria-hidden="true">
    <defs>
      <linearGradient id="wall"><stop stop-color="#102e45"/><stop offset="1" stop-color="#255c70"/></linearGradient>
      <linearGradient id="screen" x2="1" y2=".6"><stop stop-color="#109895"/><stop offset="1" stop-color="#153a60"/></linearGradient>
      <linearGradient id="beam" x2="0" y2="1"><stop stop-color="#ffedbd" stop-opacity=".52"/><stop offset="1" stop-color="#ffedbd" stop-opacity="0"/></linearGradient>
    </defs>
    <path fill="url(#wall)" d="M0 0H600V300H0z"/>
    <path v-for="i in 14" :key="'wall'+i" :d="`M${38+i*42} 0L${157+i*27} 72V203`" stroke="#95deda" opacity=".18" fill="none"/>
    <path fill="#0e263d" d="M180 199H553L620 239H98Z"/>
    <path stroke="#eecb87" d="M133 222H590"/>
    <rect x="219" y="63" width="292" height="132" fill="url(#screen)" stroke="#7cc7c6"/>
    <path v-for="i in 13" :key="'wave'+i" :d="`M220 ${120+i*5} Q330 ${241-i*7} 417 ${139+i*3} T511 ${77+i*6}`"
      fill="none" stroke="#9ce7dc" opacity=".4"/>
    <text x="249" y="115" font-family="Georgia,serif" font-size="34" fill="white">IntelliConf</text>
    <text x="250" y="135" fill="#ffde9d" font-size="10" letter-spacing="4">CONFERENCE</text>
    <g v-for="i in 5" :key="'light'+i" :transform="`translate(${21+i*114},18)`">
      <path fill="url(#beam)" :d="`M0 0h10L${285-i*75} 213h-126Z`"/>
      <rect width="12" height="5" rx="2" fill="#fff2bf"/>
    </g>
    <circle cx="425" cy="151" r="8" fill="#f5c38d"/>
    <rect x="411" y="160" width="28" height="37" rx="9" fill="#102e45"/>
    <path fill="#d9a65c" d="M402 170H448L444 207H406Z"/>
    <path stroke="#ffecb7" stroke-width="4" d="M400 170H450"/>
    <g v-for="(fill,r) in ['#21485d','#16374f','#0a2338']" :key="fill" :fill="fill">
      <g v-for="i in 15" :key="i" :transform="`translate(${39+i*39+r*10},${231+r*29+5*Math.sin(i*12+r)})`">
        <circle r="10"/><rect x="-18" y="10" width="36" height="39" rx="11" stroke="#467184"/>
      </g>
    </g>
  </svg>
</template>
