package com.github.codex.jsplite.editor;

import com.github.codex.jsplite.JspLiteParserDefinition;
import com.intellij.openapi.util.Condition;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiUtilCore;

/** 선택 영역 넓히기(Ctrl+W)가 의미 없는 토큰 묶음을 선택하지 않게 한다. */
public final class JspLiteWordSelectionFilter implements Condition<PsiElement> {
    @Override
    public boolean value(PsiElement element) {
        return PsiUtilCore.getElementType(element) != JspLiteParserDefinition.CHUNK;
    }
}
