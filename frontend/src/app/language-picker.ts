import {
  Component,
  ElementRef,
  inject,
  input,
  output,
  signal,
} from "@angular/core";
import { languages } from "./languages";
import { LanguageIcon } from "./language-icon";

@Component({
  selector: "app-language-picker",
  imports: [LanguageIcon],
  templateUrl: "./language-picker.html",
  styleUrl: "./language-picker.css",
  host: {
    "(document:pointerdown)": "dismissOutside($event)",
    "(document:focusin)": "dismissOutside($event)",
  },
})
export class LanguagePicker {
  readonly selected = input.required<(typeof languages)[number]>();
  readonly disabled = input(false);
  readonly picked = output<string>();
  protected readonly options = languages;
  protected readonly active = signal<number | null>(null);
  private readonly host = inject(ElementRef<HTMLElement>);

  protected dismissOutside(event: Event) {
    if (
      this.active() !== null &&
      !event.composedPath().includes(this.host.nativeElement)
    ) {
      this.active.set(null);
    }
  }

  protected toggle() {
    this.active.set(
      this.active() === null ? this.options.indexOf(this.selected()) : null,
    );
  }

  protected choose(index: number) {
    this.active.set(null);
    this.picked.emit(this.options[index].id);
  }

  protected navigate(event: KeyboardEvent) {
    if (event.altKey || event.ctrlKey || event.metaKey || this.disabled())
      return;
    const current = this.active();
    const count = this.options.length;
    switch (event.key) {
      case "ArrowDown":
      case "ArrowUp": {
        const step = event.key === "ArrowDown" ? 1 : -1;
        this.active.set(
          current === null
            ? this.options.indexOf(this.selected())
            : (current + count + step) % count,
        );
        break;
      }
      case "Home":
        this.active.set(0);
        break;
      case "End":
        this.active.set(count - 1);
        break;
      case "Enter":
      case " ":
        if (event.repeat) break;
        if (current === null) this.toggle();
        else this.choose(current);
        break;
      case "Tab":
        this.active.set(null);
        return;
      case "Escape":
        if (current === null) return;
        this.active.set(null);
        break;
      default: {
        if (event.key.length !== 1) return;
        const match = this.options.findIndex((lang) =>
          lang.name.toLowerCase().startsWith(event.key.toLowerCase()),
        );
        if (match === -1) return;
        this.active.set(match);
      }
    }
    event.preventDefault();
  }
}
