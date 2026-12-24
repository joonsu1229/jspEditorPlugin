package com.github.codex.jsplite.editor;

import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.intellij.lang.BracePair;
import com.intellij.lang.PairedBraceMatcher;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class JspLiteBraceMatcher implements PairedBraceMatcher {
    private static final BracePair[] PAIRS = {
            new BracePair(JspLiteTokenTypes.LBRACE, JspLiteTokenTypes.RBRACE, true),
            new BracePair(JspLiteTokenTypes.LPAREN, JspLiteTokenTypes.RPAREN, false),
            new BracePair(JspLiteTokenTypes.LBRACKET, JspLiteTokenTypes.RBRACKET, false)
    };

    @Override
    public BracePair @NotNull [] getPairs() {
        return PAIRS;
    }

    @Override
    public boolean isPairedBracesAllowedBeforeType(@NotNull IElementType leftType, @Nullable IElementType contextType) {
        return true;
    }

    @Override
    public int getCodeConstructStart(PsiFile file, int openingBraceOffset) {
        return openingBraceOffset;
    }
}
