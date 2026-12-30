package com.github.codex.jsplite.navigation;

import com.github.codex.jsplite.navigation.JspLiteUsages.Usage;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.PsiSearchHelper;
import com.intellij.psi.search.UsageSearchContext;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ${user}의 user를 자바 코드에서 모델이나 request에 담는 곳을 찾는다. */
final class JspLiteModelAttributes {
    private static final int MAX_TARGETS = 50;

    private JspLiteModelAttributes() {
    }

    static @NotNull List<Usage> find(@NotNull PsiFile file, @NotNull String name, long deadline) {
        Project project = file.getProject();
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        if (current == null || DumbService.isDumb(project)) return List.of();

        // 단어 색인으로 후보를 좁혀 모든 자바 파일을 읽지 않는다.
        List<VirtualFile> candidates = new ArrayList<>();
        PsiSearchHelper.getInstance(project).processCandidateFilesForText(GlobalSearchScope.projectScope(project), UsageSearchContext.ANY, true, name,
                candidate -> {
                    if ("java".equals(candidate.getExtension())) candidates.add(candidate);
                    return true;
                });

        Pattern added = Pattern.compile("(?:\\b(?:addAttribute|addObject|setAttribute|put)\\s*\\(|@ModelAttribute\\s*\\(\\s*(?:(?:value|name)\\s*=)?)\\s*\"("
                + Pattern.quote(name) + ")\"");
        String view = viewName(current);
        List<Usage> sameView = new ArrayList<>();
        List<Usage> others = new ArrayList<>();
        for (VirtualFile candidate : candidates) {
            if (JspLiteGotoDeclarationHandler.timedOut(deadline)) break;
            String text = JspLiteProjectFiles.textOf(candidate);
            List<Usage> result = text.contains(view) ? sameView : others;
            Matcher matcher = added.matcher(text);
            while (matcher.find() && result.size() < MAX_TARGETS) result.add(new Usage(candidate, text, matcher.start(1)));
        }
        // 이 화면을 돌려주는 컨트롤러가 있으면 같은 이름을 쓰는 다른 화면의 컨트롤러는 뺀다.
        return sameView.isEmpty() ? others : sameView;
    }

    /** /WEB-INF/views/user/list.jsp면 user/list. */
    private static String viewName(VirtualFile file) {
        String name = file.getNameWithoutExtension();
        return (file.getParent() == null ? "" : file.getParent().getName() + "/") + name;
    }
}
