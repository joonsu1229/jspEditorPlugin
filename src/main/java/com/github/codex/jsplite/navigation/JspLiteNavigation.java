package com.github.codex.jsplite.navigation;

import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.IdeFocusManager;
import org.jetbrains.annotations.NotNull;

import java.awt.Point;
import java.awt.Rectangle;

public final class JspLiteNavigation {
    private JspLiteNavigation() {
    }

    /** OpenFileDescriptor는 항상 대상을 화면 가운데로 옮기므로, 이미 보이는 위치면 스크롤 없이 커서만 옮긴다. */
    public static void navigate(@NotNull Project project, @NotNull VirtualFile file, int offset, boolean requestFocus) {
        Editor editor = FileEditorManager.getInstance(project).getSelectedTextEditor();
        if (editor == null || !file.equals(FileDocumentManager.getInstance().getFile(editor.getDocument())) || !isLineVisible(editor, offset)) {
            new OpenFileDescriptor(project, file, offset).navigate(requestFocus);
            return;
        }
        CommandProcessor.getInstance().executeCommand(project, () -> {
            // 뒤로 가기(Ctrl+Alt+Left)로 돌아올 수 있게 이동 기록을 남긴다.
            IdeDocumentHistory.getInstance(project).includeCurrentCommandAsNavigation();
            editor.getCaretModel().removeSecondaryCarets();
            editor.getSelectionModel().removeSelection();
            editor.getCaretModel().moveToOffset(offset);
            Rectangle area = editor.getScrollingModel().getVisibleArea();
            int x = editor.offsetToXY(offset).x;
            if (x < area.x || x > area.x + area.width) editor.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
        }, "", null);
        if (requestFocus) IdeFocusManager.getInstance(project).requestFocus(editor.getContentComponent(), true);
    }

    private static boolean isLineVisible(Editor editor, int offset) {
        if (offset > editor.getDocument().getTextLength() || editor.getFoldingModel().isOffsetCollapsed(offset)) return false;
        Rectangle area = editor.getScrollingModel().getVisibleArea();
        Point point = editor.offsetToXY(offset);
        return point.y >= area.y && point.y + editor.getLineHeight() <= area.y + area.height;
    }
}
