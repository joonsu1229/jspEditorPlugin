package com.github.codex.jsplite.editor;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.github.codex.jsplite.structure.JspLiteStructure;
import com.github.codex.jsplite.structure.JspLiteStructure.Tag;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.highlighter.EditorHighlighter;
import com.intellij.openapi.editor.highlighter.HighlighterIterator;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** 여는 태그의 '>'를 입력하면 닫는 태그를 넣는다. */
public final class JspLiteTypedHandler extends TypedHandlerDelegate {
    @Override
    public @NotNull Result charTyped(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        if (c != '>' || file.getFileType() != JspLiteFileType.INSTANCE || !(editor instanceof EditorEx)) return Result.CONTINUE;

        int caret = editor.getCaretModel().getOffset();
        Document document = editor.getDocument();
        EditorHighlighter highlighter = ((EditorEx) editor).getHighlighter();
        if (caret == 0 || document.getCharsSequence().charAt(caret - 1) != '>') return Result.CONTINUE;
        HighlighterIterator token = highlighter.createIterator(caret - 1);
        // JS 비교식의 '>' 등은 여기서 걸러지므로 문서 전체를 훑지 않는다.
        if (token.atEnd() || token.getTokenType() != JspLiteTokenTypes.HTML_TAG) return Result.CONTINUE;

        List<Tag> tags = JspLiteStructure.of(document.getImmutableCharSequence(), highlighter).tags();
        Tag typed = null;
        for (Tag tag : tags) {
            if (tag.end() == caret) typed = tag;
        }
        if (typed == null || !typed.needsClosing()) return Result.CONTINUE;
        boolean unclosed = false;
        for (Tag tag : tags) {
            if (tag.needsClosing() && tag.partner() == null && tag.name().equalsIgnoreCase(typed.name())) unclosed = true;
        }
        // 이미 닫는 태그가 있는 태그를 고치는 중이면 중복해서 넣지 않는다.
        if (!unclosed) return Result.CONTINUE;
        document.insertString(caret, "</" + typed.name() + ">");
        return Result.STOP;
    }
}
