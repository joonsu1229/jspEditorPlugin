package com.github.codex.jsplite.navigation;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.ex.AnActionListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ScrollingModel;
import com.intellij.openapi.editor.event.CaretEvent;
import com.intellij.openapi.editor.event.CaretListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * .js 파일의 이동은 IDE나 다른 플러그인이 처리하고 항상 대상을 화면 가운데로 옮긴다.
 * 이동 결과는 그대로 쓰고, 같은 파일에서 이미 보이던 위치로 갔을 때만 원래 스크롤 위치로 되돌린다.
 */
public final class JspLiteScriptScrollKeeper implements AnActionListener {
    private static final Set<String> ACTIONS = Set.of("GotoDeclaration", "GotoDeclarationOnly", "GotoImplementation", "ShowUsages");
    /** 화면 끝에서 커서를 옮길 때 생기는 한두 줄 스크롤은 이동으로 보지 않는다. */
    private static final int MIN_JUMP_LINES = 3;
    /** 호출한 곳 목록에서 고르는 시간까지 기다린다. */
    private static final long TIMEOUT_NANOS = 30_000_000_000L;
    private static final Key<Disposable> ACTIVE = Key.create("jsp.lite.scroll.keeper");

    @Override
    public void beforeActionPerformed(@NotNull AnAction action, @NotNull AnActionEvent event) {
        String id = ActionManager.getInstance().getId(action);
        if (id == null || !ACTIONS.contains(id)) return;
        Editor editor = event.getData(CommonDataKeys.EDITOR);
        if (editor == null || editor.isDisposed()) return;
        VirtualFile file = FileDocumentManager.getInstance().getFile(editor.getDocument());
        if (file != null && "js".equalsIgnoreCase(file.getExtension())) keep(editor);
    }

    private static void keep(Editor editor) {
        stop(editor);
        ScrollingModel scrolling = editor.getScrollingModel();
        int savedY = scrolling.getVerticalScrollOffset();
        int savedX = scrolling.getHorizontalScrollOffset();
        int height = scrolling.getVisibleArea().height;
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        Disposable active = Disposer.newDisposable("JSP Lite scroll keeper");
        editor.putUserData(ACTIVE, active);
        editor.getCaretModel().addCaretListener(new CaretListener() {
            @Override
            public void caretPositionChanged(@NotNull CaretEvent caretEvent) {
                // 커서가 움직이기 전에 이미 스크롤됐다면 사용자가 직접 화면을 옮긴 것이다.
                if (System.nanoTime() > deadline || scrolling.getVerticalScrollOffset() != savedY) {
                    stop(editor);
                    return;
                }
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (editor.isDisposed() || editor.getUserData(ACTIVE) != active) return;
                    // 애니메이션 중이면 현재 값이 아니라 목적지를 봐야 한다.
                    int target = scrolling.getVisibleAreaOnScrollingFinished().y;
                    if (target == savedY) return;
                    stop(editor);
                    int lineHeight = editor.getLineHeight();
                    int caretY = editor.offsetToXY(editor.getCaretModel().getOffset()).y;
                    boolean wasVisible = caretY >= savedY && caretY + lineHeight <= savedY + height;
                    if (!wasVisible || Math.abs(target - savedY) < MIN_JUMP_LINES * lineHeight) return;
                    scrolling.disableAnimation();
                    try {
                        scrolling.scroll(savedX, savedY);
                    } finally {
                        scrolling.enableAnimation();
                    }
                });
            }
        }, active);
    }

    private static void stop(Editor editor) {
        Disposable active = editor.getUserData(ACTIVE);
        editor.putUserData(ACTIVE, null);
        if (active != null) Disposer.dispose(active);
    }
}
