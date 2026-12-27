import { Component, input } from "@angular/core";

@Component({
  selector: "app-language-icon",
  host: { "aria-hidden": "true" },
  templateUrl: "./language-icon.html",
  styles: `
    :host {
      display: block;
      flex: none;
      width: 36px;
      height: 36px;
    }
    :host svg[viewBox] {
      display: block;
      width: 100%;
      height: 100%;
      stroke: none;
    }
    :host(.compact) { width: 28px; height: 28px; }
  `,
})
export class LanguageIcon {
  readonly language = input.required<string>();
}
