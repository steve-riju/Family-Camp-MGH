import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * Decorative pulli kolam (dot-and-loop pattern drawn at Tamil doorsteps in January). Drawn once on load;
 * static when the user prefers reduced motion. Purely decorative, hidden from assistive technology.
 */
@Component({
  selector: 'app-kolam',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true', class: 'kolam' },
  template: `
    <svg viewBox="-26 -26 252 252" focusable="false">
      <g class="kolam__lines" fill="none" stroke-linecap="round" stroke-linejoin="round">
        <path class="kolam__big" pathLength="1" d="M166.6,33.4Q233.2,100 166.6,166.6Q100,233.2 33.4,166.6Q-33.2,100 33.4,33.4Q100,-33.2 166.6,33.4Z" />
        <path class="kolam__weave" pathLength="1" d="M74,54Q84,64 74,74Q64,84 54,74Q44,64 54,54Q64,44 74,54ZM110,54Q120,64 110,74Q100,84 90,74Q80,64 90,54Q100,44 110,54ZM146,54Q156,64 146,74Q136,84 126,74Q116,64 126,54Q136,44 146,54ZM74,90Q84,100 74,110Q64,120 54,110Q44,100 54,90Q64,80 74,90ZM110,90Q120,100 110,110Q100,120 90,110Q80,100 90,90Q100,80 110,90ZM146,90Q156,100 146,110Q136,120 126,110Q116,100 126,90Q136,80 146,90ZM74,126Q84,136 74,146Q64,156 54,146Q44,136 54,126Q64,116 74,126ZM110,126Q120,136 110,146Q100,156 90,146Q80,136 90,126Q100,116 110,126ZM146,126Q156,136 146,146Q136,156 126,146Q116,136 126,126Q136,116 146,126Z" />
        <path class="kolam__small" pathLength="1" d="M53,39Q60,46 53,53Q46,60 39,53Q32,46 39,39Q46,32 53,39ZM89,39Q96,46 89,53Q82,60 75,53Q68,46 75,39Q82,32 89,39ZM125,39Q132,46 125,53Q118,60 111,53Q104,46 111,39Q118,32 125,39ZM161,39Q168,46 161,53Q154,60 147,53Q140,46 147,39Q154,32 161,39ZM53,75Q60,82 53,89Q46,96 39,89Q32,82 39,75Q46,68 53,75ZM89,75Q96,82 89,89Q82,96 75,89Q68,82 75,75Q82,68 89,75ZM125,75Q132,82 125,89Q118,96 111,89Q104,82 111,75Q118,68 125,75ZM161,75Q168,82 161,89Q154,96 147,89Q140,82 147,75Q154,68 161,75ZM53,111Q60,118 53,125Q46,132 39,125Q32,118 39,111Q46,104 53,111ZM89,111Q96,118 89,125Q82,132 75,125Q68,118 75,111Q82,104 89,111ZM125,111Q132,118 125,125Q118,132 111,125Q104,118 111,111Q118,104 125,111ZM161,111Q168,118 161,125Q154,132 147,125Q140,118 147,111Q154,104 161,111ZM53,147Q60,154 53,161Q46,168 39,161Q32,154 39,147Q46,140 53,147ZM89,147Q96,154 89,161Q82,168 75,161Q68,154 75,147Q82,140 89,147ZM125,147Q132,154 125,161Q118,168 111,161Q104,154 111,147Q118,140 125,147ZM161,147Q168,154 161,161Q154,168 147,161Q140,154 147,147Q154,140 161,147Z" />
        <path class="kolam__petals" pathLength="1" d="M-6,84Q-28,100 -6,116M206,84Q228,100 206,116M84,-6Q100,-28 116,-6M84,206Q100,228 116,206" />
      </g>
      <g class="kolam__dots">
        <circle cx="46" cy="46" r="3.2" />
        <circle cx="82" cy="46" r="3.2" />
        <circle cx="118" cy="46" r="3.2" />
        <circle cx="154" cy="46" r="3.2" />
        <circle cx="46" cy="82" r="3.2" />
        <circle cx="82" cy="82" r="3.2" />
        <circle cx="118" cy="82" r="3.2" />
        <circle cx="154" cy="82" r="3.2" />
        <circle cx="46" cy="118" r="3.2" />
        <circle cx="82" cy="118" r="3.2" />
        <circle cx="118" cy="118" r="3.2" />
        <circle cx="154" cy="118" r="3.2" />
        <circle cx="46" cy="154" r="3.2" />
        <circle cx="82" cy="154" r="3.2" />
        <circle cx="118" cy="154" r="3.2" />
        <circle cx="154" cy="154" r="3.2" />
      </g>
    </svg>
  `,
})
export class KolamComponent {}
