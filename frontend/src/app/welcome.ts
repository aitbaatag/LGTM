import { Component, DestroyRef, inject, Injectable, signal } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class PlaygroundNavigation {
  readonly playing = signal(location.hash === '#playground');
  // Keep the editor mounted after first entry so Back preserves the draft and undo stack.
  readonly opened = signal(this.playing());

  constructor() {
    const navigate = () => {
      const playing = location.hash === '#playground';
      if (playing) this.opened.set(true);
      this.playing.set(playing);
      requestAnimationFrame(() => {
        document.querySelector<HTMLElement>(playing ? '.cm-content' : '.enter')?.focus({preventScroll: true});
        window.scrollTo(0, 0);
      });
    };
    window.addEventListener('hashchange', navigate);
    inject(DestroyRef).onDestroy(() => window.removeEventListener('hashchange', navigate));
  }
}

@Component({
  selector: 'app-welcome',
  templateUrl: './welcome.html',
  styleUrl: './welcome.css',
})
export class Welcome {}
