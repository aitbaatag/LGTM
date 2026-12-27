import {
  AfterViewInit,
  Component,
  ElementRef,
  OnDestroy,
  input,
  output,
  viewChild,
} from "@angular/core";
import { languages } from "./languages";
import { HighlightStyle, syntaxHighlighting } from "@codemirror/language";
import { Prec } from "@codemirror/state";
import { EditorView, keymap } from "@codemirror/view";
import { tags as t } from "@lezer/highlight";
import { basicSetup } from "codemirror";
import { editorEditing } from "./editor-editing";

const theme = EditorView.theme({
  "&": {
    color: "var(--text)",
    backgroundColor: "var(--surface)",
    fontSize: "14.5px",
  },
  ".cm-scroller": {
    fontFamily: "'IBM Plex Mono', ui-monospace, monospace",
    lineHeight: "1.6",
  },
  ".cm-content": { caretColor: "var(--primary)", padding: "16px 0" },
  ".cm-cursor": { borderLeftColor: "var(--primary)", borderLeftWidth: "2px" },
  ".cm-gutters": {
    backgroundColor: "var(--surface)",
    color: "var(--gutter)",
    border: "none",
  },
  ".cm-activeLineGutter": {
    backgroundColor: "var(--active)",
    color: "var(--primary)",
  },
  ".cm-matchingBracket": {
    backgroundColor: "var(--selection)",
    outline: "none",
  },
  "&.cm-focused": { outline: "none" },
});

const highlight = HighlightStyle.define([
  { tag: [t.keyword, t.modifier, t.controlKeyword], color: "var(--keyword)" },
  { tag: [t.typeName, t.className, t.namespace], color: "var(--type)" },
  { tag: [t.string, t.special(t.string)], color: "var(--string)" },
  { tag: [t.number, t.bool, t.atom], color: "var(--number)" },
  { tag: [t.function(t.variableName), t.macroName], color: "var(--function)" },
  {
    tag: [t.comment, t.lineComment, t.blockComment],
    color: "var(--comment)",
    fontStyle: "italic",
  },
  { tag: [t.operator, t.punctuation], color: "var(--text)" },
  { tag: t.meta, color: "var(--keyword)" },
]);

@Component({
  selector: "app-code-editor",
  template: `<div #host class="editor-host"></div>`,
  host: { style: "display: contents" },
})
export class CodeEditor implements AfterViewInit, OnDestroy {
  readonly initial = input("");
  readonly language = input.required<(typeof languages)[number]>();
  readonly position = output<string>();
  readonly changed = output<string>();
  readonly runRequested = output<void>();

  private readonly host =
    viewChild.required<ElementRef<HTMLDivElement>>("host");
  private view?: EditorView;

  ngAfterViewInit(): void {
    this.view = new EditorView({
      parent: this.host().nativeElement,
      doc: this.initial(),
      extensions: [
        Prec.highest(
          keymap.of([
            {
              key: "Mod-Enter",
              run: () => {
                this.runRequested.emit();
                return true;
              },
            },
          ]),
        ),
        basicSetup,
        editorEditing,
        this.language().syntax(),
        theme,
        syntaxHighlighting(highlight),
        EditorView.contentAttributes.of({
          "aria-label": this.language().name + " source code",
        }),
        EditorView.updateListener.of((u) => {
          if (u.selectionSet || u.docChanged) {
            const head = u.state.selection.main.head;
            const line = u.state.doc.lineAt(head);
            this.position.emit(
              `Ln ${line.number}, Col ${head - line.from + 1}`,
            );
          }
          if (u.docChanged) {
            this.changed.emit(u.state.doc.toString());
          }
        }),
      ],
    });
  }

  /** Replaces the whole document, for "Reset example". */
  setText(text: string): void {
    this.view?.dispatch({
      selection: { anchor: 0 },
      scrollIntoView: true,
      changes: { from: 0, to: this.view.state.doc.length, insert: text },
    });
  }

  ngOnDestroy(): void {
    this.view?.destroy();
  }
}
