import { indentWithTab, insertNewlineKeepIndent } from '@codemirror/commands';
import { indentUnit } from '@codemirror/language';
import { EditorState, Prec } from '@codemirror/state';
import { EditorView, keymap } from '@codemirror/view';

export const editorEditing = [
  indentUnit.of('    '),
  EditorState.tabSize.of(4),
  // Enter uses the language's indentation rules from basicSetup.
  Prec.high(keymap.of([{ key: 'Shift-Enter', run: insertNewlineKeepIndent }])),
  keymap.of([indentWithTab]),
  EditorView.theme({
    // CodeMirror paints selections behind the line content.
    '.cm-activeLine': {
      backgroundColor: 'color-mix(in srgb, var(--primary) 6%, transparent)',
    },
    '&.cm-focused > .cm-scroller > .cm-selectionLayer .cm-selectionBackground, .cm-selectionBackground': {
      backgroundColor: 'color-mix(in srgb, var(--primary) 32%, var(--surface))',
    },
    '.cm-selectionMatch': {
      backgroundColor: 'color-mix(in srgb, var(--primary) 13%, transparent)',
      boxShadow: 'inset 0 -1px var(--primary)',
    },
  }),
];
