package com.github.codex.jsplite.structure;

import com.github.codex.jsplite.structure.JspLiteStructure.Function;
import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.PresentationData;
import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.StructureViewModelBase;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.util.treeView.smartTree.Sorter;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.lang.PsiStructureViewFactory;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Structure 창과 Ctrl+F12에 파일 안의 함수 목록을 보여준다. */
public final class JspLiteStructureViewFactory implements PsiStructureViewFactory {
    /** ajax 옵션의 콜백은 이름이 반복되기만 해서 목록에 넣지 않는다. */
    private static final Set<String> CALLBACK_NAMES = Set.of("success", "error", "complete", "beforeSend", "done", "fail", "always");

    @Override
    public @Nullable StructureViewBuilder getStructureViewBuilder(@NotNull PsiFile file) {
        return new TreeBasedStructureViewBuilder() {
            @Override
            public @NotNull StructureViewModel createStructureViewModel(@Nullable Editor editor) {
                return new StructureViewModelBase(file, editor, new FileElement(file)).withSorters(Sorter.ALPHA_SORTER);
            }

            @Override
            public boolean isRootNodeShown() {
                return false;
            }
        };
    }

    private static final class FileElement implements StructureViewTreeElement {
        private final PsiFile file;

        private FileElement(PsiFile file) {
            this.file = file;
        }

        @Override
        public Object getValue() {
            return file;
        }

        @Override
        public @NotNull ItemPresentation getPresentation() {
            return new PresentationData(file.getName(), null, file.getIcon(0), null);
        }

        @Override
        public TreeElement @NotNull [] getChildren() {
            List<TreeElement> children = new ArrayList<>();
            if (!file.isValid()) return TreeElement.EMPTY_ARRAY;
            for (Function function : JspLiteStructure.of(file).functions()) {
                if (CALLBACK_NAMES.contains(function.name())) continue;
                PsiElement leaf = file.findElementAt(function.nameOffset());
                if (leaf != null) children.add(new FunctionElement(leaf, function));
            }
            return children.toArray(TreeElement.EMPTY_ARRAY);
        }

        @Override
        public void navigate(boolean requestFocus) {
        }

        @Override
        public boolean canNavigate() {
            return false;
        }

        @Override
        public boolean canNavigateToSource() {
            return false;
        }
    }

    private static final class FunctionElement implements StructureViewTreeElement {
        private final PsiElement leaf;
        private final String name;
        private final boolean java;

        private FunctionElement(PsiElement leaf, Function function) {
            this.leaf = leaf;
            this.name = function.name();
            this.java = function.java();
        }

        @Override
        public Object getValue() {
            return leaf;
        }

        @Override
        public @NotNull ItemPresentation getPresentation() {
            return new PresentationData(name + "()", java ? "Java" : null, java ? AllIcons.Nodes.Method : AllIcons.Nodes.Function, null);
        }

        @Override
        public TreeElement @NotNull [] getChildren() {
            return TreeElement.EMPTY_ARRAY;
        }

        @Override
        public void navigate(boolean requestFocus) {
            if (!canNavigate()) return;
            new OpenFileDescriptor(leaf.getProject(), leaf.getContainingFile().getVirtualFile(), leaf.getTextOffset()).navigate(requestFocus);
        }

        @Override
        public boolean canNavigate() {
            return leaf.isValid() && leaf.getContainingFile().getVirtualFile() != null;
        }

        @Override
        public boolean canNavigateToSource() {
            return canNavigate();
        }
    }
}
