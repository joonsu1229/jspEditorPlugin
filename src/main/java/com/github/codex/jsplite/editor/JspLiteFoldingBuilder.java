package com.github.codex.jsplite.editor;

import com.github.codex.jsplite.structure.JspLiteStructure;
import com.github.codex.jsplite.structure.JspLiteStructure.Function;
import com.github.codex.jsplite.structure.JspLiteStructure.Tag;
import com.intellij.lang.ASTNode;
import com.intellij.lang.folding.FoldingBuilderEx;
import com.intellij.lang.folding.FoldingDescriptor;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** 여러 줄에 걸친 함수, 스크립틀릿, 주석, script/style, 커스텀 태그를 접는다. */
public final class JspLiteFoldingBuilder extends FoldingBuilderEx implements DumbAware {
    /** FoldingDescriptor.EMPTY_ARRAY는 IntelliJ 2022.2에 없다. */
    private static final FoldingDescriptor[] NO_DESCRIPTORS = new FoldingDescriptor[0];
    @Override
    public FoldingDescriptor @NotNull [] buildFoldRegions(@NotNull PsiElement root, @NotNull Document document, boolean quick) {
        if (!(root instanceof PsiFile)) return NO_DESCRIPTORS;
        PsiFile file = (PsiFile) root;
        JspLiteStructure structure = JspLiteStructure.of(file);
        List<FoldingDescriptor> result = new ArrayList<>();
        for (TextRange comment : structure.comments()) {
            String start = document.getText(TextRange.create(comment.getStartOffset(), Math.min(comment.getEndOffset(), comment.getStartOffset() + 4)));
            add(result, file, document, comment, start.startsWith("<%--") ? "<%--...--%>" : start.startsWith("<!--") ? "<!--...-->" : "/*...*/");
        }
        for (TextRange scriptlet : structure.scriptlets()) add(result, file, document, scriptlet, "<%...%>");
        for (Function function : structure.functions()) {
            if (function.body() != null) add(result, file, document, function.body(), "{...}");
        }
        for (Tag tag : structure.tags()) {
            if (tag.closing() || tag.partner() == null || tag.partner().start() <= tag.end()) continue;
            boolean foldable = tag.prefixed() || "script".equalsIgnoreCase(tag.name()) || "style".equalsIgnoreCase(tag.name());
            if (foldable) add(result, file, document, TextRange.create(tag.end(), tag.partner().start()), "...");
        }
        return result.toArray(NO_DESCRIPTORS);
    }

    private static void add(List<FoldingDescriptor> result, PsiFile file, Document document, TextRange range, String placeholder) {
        if (range.getEndOffset() > document.getTextLength()) return;
        if (document.getLineNumber(range.getStartOffset()) == document.getLineNumber(range.getEndOffset())) return;
        ASTNode node = file.getNode().findLeafElementAt(range.getStartOffset());
        if (node != null) result.add(new FoldingDescriptor(node, range, null, placeholder));
    }

    @Override
    public @NotNull String getPlaceholderText(@NotNull ASTNode node) {
        return "...";
    }

    @Override
    public boolean isCollapsedByDefault(@NotNull ASTNode node) {
        return false;
    }
}
