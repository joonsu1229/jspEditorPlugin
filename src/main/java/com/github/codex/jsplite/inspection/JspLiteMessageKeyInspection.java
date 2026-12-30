package com.github.codex.jsplite.inspection;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.project.JspLiteMessages;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** .properties에 없는 메시지 키를 알린다. */
public final class JspLiteMessageKeyInspection extends LocalInspectionTool {
    @Override
    public ProblemDescriptor @NotNull [] checkFile(@NotNull PsiFile file, @NotNull InspectionManager manager, boolean isOnTheFly) {
        if (file.getFileType() != JspLiteFileType.INSTANCE) return ProblemDescriptor.EMPTY_ARRAY;
        // <fmt:bundle prefix="...">는 안쪽 키 앞에 prefix를 붙이므로 실제 키를 알 수 없다.
        if (file.getText().contains("<fmt:bundle")) return ProblemDescriptor.EMPTY_ARRAY;
        List<JspLiteMessages.Use> uses = JspLiteMessages.uses(file, JspLiteProjectFiles.variables(file));
        if (uses.isEmpty()) return ProblemDescriptor.EMPTY_ARRAY;

        Collection<VirtualFile> propertyFiles = JspLiteMessages.propertyFiles(file.getProject());
        List<ProblemDescriptor> problems = new ArrayList<>();
        for (JspLiteMessages.Use use : uses) {
            if (use.hasDefault() || use.keys().isEmpty() || !JspLiteMessages.isMissing(propertyFiles, use.keys())) continue;
            problems.add(manager.createProblemDescriptor(file, use.range(), "메시지 키를 찾을 수 없습니다: " + use.keys().get(0),
                    ProblemHighlightType.GENERIC_ERROR_OR_WARNING, isOnTheFly));
        }
        return problems.toArray(ProblemDescriptor.EMPTY_ARRAY);
    }
}
