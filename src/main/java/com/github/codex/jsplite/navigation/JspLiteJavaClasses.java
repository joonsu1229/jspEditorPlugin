package com.github.codex.jsplite.navigation;

import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 스크립틀릿의 클래스 이름을 page import 기준으로 찾는다. 타입 분석은 하지 않고 파일 이름 인덱스만 쓴다. */
final class JspLiteJavaClasses {
    private JspLiteJavaClasses() {
    }

    static @Nullable VirtualFile find(@NotNull PsiFile file, @NotNull String text, int offset) {
        int start = offset;
        while (start > 0 && isQualifiedPart(text.charAt(start - 1))) start--;
        int end = offset;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) end++;
        String qualified = text.substring(start, end);
        String name = qualified.substring(qualified.lastIndexOf('.') + 1);
        if (name.isEmpty() || !Character.isUpperCase(name.charAt(0))) return null;

        Project project = file.getProject();
        if (DumbService.isDumb(project)) return null;
        List<String> paths = new ArrayList<>();
        if (qualified.indexOf('.') > 0) {
            paths.add(qualified.replace('.', '/'));
        } else {
            for (String imported : JspLiteProjectFiles.imports(file)) {
                if (imported.endsWith("." + name)) paths.add(0, imported.replace('.', '/'));
                else if (imported.endsWith(".*")) paths.add(imported.substring(0, imported.length() - 1).replace('.', '/') + name);
            }
            paths.add("java/lang/" + name);
        }
        VirtualFile source = find(FilenameIndex.getVirtualFilesByName(name + ".java", GlobalSearchScope.projectScope(project)), paths, ".java");
        return source != null ? source
                : find(FilenameIndex.getVirtualFilesByName(name + ".class", GlobalSearchScope.allScope(project)), paths, ".class");
    }

    private static @Nullable VirtualFile find(Collection<VirtualFile> candidates, List<String> paths, String extension) {
        for (String path : paths) {
            for (VirtualFile candidate : candidates) {
                if (candidate.getPath().endsWith("/" + path + extension)) return candidate;
            }
        }
        return null;
    }

    private static boolean isQualifiedPart(char c) {
        return c == '.' || Character.isJavaIdentifierPart(c);
    }
}
