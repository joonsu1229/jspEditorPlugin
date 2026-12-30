package com.github.codex.jsplite.inspection;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.github.codex.jsplite.structure.JspLiteStructure;
import com.github.codex.jsplite.structure.JspLiteStructure.Tag;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTML에 그대로 출력되는 ${값}을 알린다. 오래된 화면에서는 경고가 많을 수 있어 기본으로 꺼 둔다. */
public final class JspLiteUnescapedElInspection extends LocalInspectionTool {
    /** 비교식이나 함수 호출은 빼고 값을 그대로 찍는 식만 본다. */
    private static final Pattern VALUE = Pattern.compile("\\$\\{\\s*(([A-Za-z_]\\w*)(?:\\.\\w+|\\[[^\\]{}]*])*)\\s*}");
    private static final Pattern SAFE = Pattern.compile("(?:^|\\.)contextPath$|\\.(?:index|count|first|last|size|length)$");

    @Override
    public ProblemDescriptor @NotNull [] checkFile(@NotNull PsiFile file, @NotNull InspectionManager manager, boolean isOnTheFly) {
        if (file.getFileType() != JspLiteFileType.INSTANCE) return ProblemDescriptor.EMPTY_ARRAY;
        JspLiteStructure structure = JspLiteStructure.of(file);
        String text = structure.textWithoutComments();
        // 화면 안에서 c:set으로 만든 값(경로 등)은 사용자 입력이 아닌 경우가 대부분이다.
        Set<String> local = JspLiteProjectFiles.variables(file).keySet();
        Set<String> prefixes = new HashSet<>();
        JspLiteProjectFiles.taglibs(file).forEach(taglib -> prefixes.add(taglib.prefix()));

        List<ProblemDescriptor> problems = new ArrayList<>();
        Matcher matcher = VALUE.matcher(text);
        while (matcher.find()) {
            ProgressManager.checkCanceled();
            if (local.contains(matcher.group(2)) || SAFE.matcher(matcher.group(1)).find()) continue;
            int start = matcher.start();
            if (isInsideCode(structure, text, start)) continue;
            Tag tag = innermostTag(structure, start);
            if (tag != null && tag.prefixed()) continue;
            String replacement = null;
            if (tag == null && prefixes.contains("c")) replacement = "<c:out value=\"" + matcher.group().replace('"', '\'') + "\"/>";
            else if (tag != null && prefixes.contains("fn")) replacement = "${fn:escapeXml(" + matcher.group(1) + ")}";
            LocalQuickFix[] fixes = replacement == null ? LocalQuickFix.EMPTY_ARRAY : new LocalQuickFix[]{new EscapeFix(replacement)};
            problems.add(manager.createProblemDescriptor(file, TextRange.create(start, matcher.end()),
                    "HTML 이스케이프 없이 출력됩니다. 사용자가 입력한 값이면 XSS 위험이 있습니다",
                    ProblemHighlightType.GENERIC_ERROR_OR_WARNING, isOnTheFly, fixes));
        }
        return problems.toArray(ProblemDescriptor.EMPTY_ARRAY);
    }

    /** 스크립트, 스타일, 스크립틀릿 안은 이스케이프 방법이 달라 보지 않는다. */
    private static boolean isInsideCode(JspLiteStructure structure, String text, int offset) {
        if (text.lastIndexOf("<%", offset) > text.lastIndexOf("%>", offset)) return true;
        for (Tag tag : structure.tags()) {
            if (tag.start() > offset) return false;
            if (tag.closing() || tag.end() > offset) continue;
            if (!"script".equalsIgnoreCase(tag.name()) && !"style".equalsIgnoreCase(tag.name())) continue;
            if (tag.partner() == null || tag.partner().start() > offset) return true;
        }
        return false;
    }

    private static Tag innermostTag(JspLiteStructure structure, int offset) {
        Tag result = null;
        for (Tag tag : structure.tags()) {
            if (tag.start() < offset && tag.end() > offset && (result == null || tag.start() > result.start())) result = tag;
        }
        return result;
    }

    private static final class EscapeFix implements LocalQuickFix {
        private final String replacement;

        private EscapeFix(String replacement) {
            this.replacement = replacement;
        }

        @Override
        public @NotNull String getName() {
            return replacement + "(으)로 바꾸기";
        }

        @Override
        public @NotNull String getFamilyName() {
            return "HTML 이스케이프 적용";
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiFile file = descriptor.getPsiElement().getContainingFile();
            Document document = file.getViewProvider().getDocument();
            TextRange range = descriptor.getTextRangeInElement();
            if (document != null && range != null) document.replaceString(range.getStartOffset(), range.getEndOffset(), replacement);
        }
    }
}
