package com.amrai.toolwindow.chat.editor.actions;

import static java.util.Objects.requireNonNull;

import com.intellij.icons.AllIcons.Actions;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.amrai.ui.OverlayUtil;
import com.amrai.util.EditorDiffUtil;
import com.amrai.util.EditorUtil;
import java.awt.Point;
import java.awt.event.ActionEvent;
import javax.swing.AbstractAction;
import org.jetbrains.annotations.Nullable;

public class DiffAction extends AbstractAction {

  private final EditorEx editor;
  private final Point locationOnScreen;

  public DiffAction(EditorEx editor, @Nullable Point locationOnScreen) {
    super("Diff Selection", Actions.DiffWithClipboard);
    this.editor = editor;
    this.locationOnScreen = locationOnScreen;
  }

  @Override
  public void actionPerformed(ActionEvent event) {
    var project = requireNonNull(editor.getProject());
    var mainEditor = FileEditorManager.getInstance(project).getSelectedTextEditor();
    if (mainEditor == null || !EditorUtil.hasSelection(mainEditor)) {
      OverlayUtil.showSelectedEditorSelectionWarning(project, locationOnScreen);
      return;
    }

    EditorDiffUtil.showDiff(
        project,
        editor,
        requireNonNull(mainEditor.getSelectionModel().getSelectedText()));
  }
}
