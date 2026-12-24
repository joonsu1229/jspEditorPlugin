package com.github.codex.jsplite.editor;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.github.codex.jsplite.structure.JspLiteStructure;
import com.github.codex.jsplite.structure.JspLiteStructure.Tag;
import com.intellij.codeInsight.highlighting.HighlightUsagesHandlerBase;
import com.intellij.codeInsight.highlighting.HighlightUsagesHandlerFactoryBase;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiUtilCore;
import com.intellij.util.Consumer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** 커서가 태그 이름에 있으면 짝이 되는 태그를 함께 강조한다. */
public final class JspLiteTagHighlightFactory extends HighlightUsagesHandlerFactoryBase {
    @Override
    public @Nullable HighlightUsagesHandlerBase<?> createHighlightUsagesHandler(@NotNull Editor editor, @NotNull PsiFile file,
                                                                               @NotNull PsiElement target) {
        if (file.getFileType() != JspLiteFileType.INSTANCE) return null;
        if (PsiUtilCore.getElementType(target) != JspLiteTokenTypes.HTML_TAG) return null;
        Tag tag = JspLiteStructure.of(file).tagNameAt(target.getTextRange().getStartOffset());
        return tag == null || tag.partner() == null ? null : new Handler(editor, file, target, tag);
    }

    private static final class Handler extends HighlightUsagesHandlerBase<PsiElement> {
        private final PsiElement target;
        private final Tag tag;

        private Handler(Editor editor, PsiFile file, PsiElement target, Tag tag) {
            super(editor, file);
            this.target = target;
            this.tag = tag;
        }

        @Override
        public @NotNull List<PsiElement> getTargets() {
            return List.of(target);
        }

        @Override
        protected void selectTargets(@NotNull List<? extends PsiElement> targets, @NotNull Consumer<? super List<? extends PsiElement>> consumer) {
            consumer.consume(targets);
        }

        @Override
        public void computeUsages(@NotNull List<? extends PsiElement> targets) {
            myReadUsages.add(tag.nameRange());
            myReadUsages.add(tag.partner().nameRange());
        }
    }
}
