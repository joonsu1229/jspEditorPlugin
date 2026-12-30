package com.github.codex.jsplite.inspection;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** include한 파일이 없거나 자기 자신이면 알린다. */
public final class JspLiteIncludeInspection extends LocalInspectionTool {
    @Override
    public ProblemDescriptor @NotNull [] checkFile(@NotNull PsiFile file, @NotNull InspectionManager manager, boolean isOnTheFly) {
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        if (file.getFileType() != JspLiteFileType.INSTANCE || current == null) return ProblemDescriptor.EMPTY_ARRAY;
        List<ProblemDescriptor> problems = new ArrayList<>();
        for (JspLiteProjectFiles.Link include : JspLiteProjectFiles.factsOf(file).includes()) {
            if (include.dynamic() || include.range().isEmpty()) continue;
            String message = null;
            if (current.equals(JspLiteProjectFiles.resolve(file.getProject(), current, include.path()))) {
                message = "자기 자신을 include합니다";
            } else if (JspLiteProjectFiles.isMissingPage(file.getProject(), current, include.path())) {
                message = "파일을 찾을 수 없습니다: " + include.path();
            }
            if (message != null) {
                problems.add(manager.createProblemDescriptor(file, include.range(), message, ProblemHighlightType.GENERIC_ERROR_OR_WARNING, isOnTheFly));
            }
        }
        return problems.toArray(ProblemDescriptor.EMPTY_ARRAY);
    }
}
