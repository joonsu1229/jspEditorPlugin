package com.github.codex.jsplite.inspection;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.github.codex.jsplite.structure.JspLiteStructure;
import com.github.codex.jsplite.structure.JspLiteStructure.Tag;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 짝이 맞지 않는 커스텀 태그를 알린다. HTML 태그는 생략이 허용되고 조건문으로 나뉘는 일이 많아 검사하지 않는다. */
public final class JspLiteUnclosedTagInspection extends LocalInspectionTool {
    @Override
    public ProblemDescriptor @NotNull [] checkFile(@NotNull PsiFile file, @NotNull InspectionManager manager, boolean isOnTheFly) {
        if (file.getFileType() != JspLiteFileType.INSTANCE) return ProblemDescriptor.EMPTY_ARRAY;
        List<Tag> broken = new ArrayList<>();
        for (Tag tag : JspLiteStructure.of(file).tags()) {
            if (tag.prefixed() && tag.partner() == null && (tag.closing() || tag.needsClosing())) broken.add(tag);
        }
        if (broken.isEmpty()) return ProblemDescriptor.EMPTY_ARRAY;

        // <o:p>, <v:shape>처럼 taglib가 아닌 XML 네임스페이스는 제외한다.
        Set<String> prefixes = new HashSet<>(Set.of("jsp", "c", "fmt"));
        JspLiteProjectFiles.taglibs(file).forEach(taglib -> prefixes.add(taglib.prefix()));
        List<ProblemDescriptor> problems = new ArrayList<>();
        for (Tag tag : broken) {
            if (!prefixes.contains(tag.prefix())) continue;
            String message = tag.closing() ? "여는 <" + tag.name() + "> 태그가 없습니다" : "<" + tag.name() + "> 태그가 닫히지 않았습니다";
            problems.add(manager.createProblemDescriptor(file, tag.nameRange(), message, ProblemHighlightType.GENERIC_ERROR_OR_WARNING, isOnTheFly));
        }
        return problems.toArray(ProblemDescriptor.EMPTY_ARRAY);
    }
}
