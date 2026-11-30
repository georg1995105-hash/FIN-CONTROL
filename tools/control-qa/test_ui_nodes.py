import unittest
import xml.etree.ElementTree as ET
from ui_nodes import find_node, focused_editor, selected_destination, scroll_gesture, keyboard_input_visible

class UiNodesTests(unittest.TestCase):
    def test_ime_window_without_drawn_input_view_is_not_a_keyboard(self):
        self.assertFalse(keyboard_input_visible(b'  mInputShown=true\n  mIsInputViewShown=false\n'))
        self.assertFalse(keyboard_input_visible(b'  mInputShown=false\n  mIsInputViewShown=true\n'))
        self.assertFalse(keyboard_input_visible(b'History: mInputShown=true\nHistory: mIsInputViewShown=true\n'))
        self.assertTrue(keyboard_input_visible(b'  mInputShown=true\n  mIsInputViewShown=true\n'))
        self.assertTrue(keyboard_input_visible(b'  mInputShown=true\n  mIsInputViewShown=true mStatusIcon=0\n'))
        self.assertFalse(keyboard_input_visible(b'  mInputShown=trueish\n  mIsInputViewShown=true mStatusIcon=0\n'))
        self.assertFalse(keyboard_input_visible(b'History: mInputShown=true\nHistory: mIsInputViewShown=true mStatusIcon=0\n'))
    def test_navigation_selection_uses_ancestor_without_tapping(self):
        root=ET.fromstring('<hierarchy><node selected="true"><node text="Главная" selected="false"/></node><node text="Меню" selected="false"/></hierarchy>')
        self.assertTrue(selected_destination(root,'Главная'))
        self.assertFalse(selected_destination(root,'Меню'))
    def test_chat_scroll_uses_message_viewport_above_fixed_composer(self):
        root=ET.fromstring('<hierarchy><node bounds="[0,0][1080,2400]"><node class="android.view.View" enabled="true" scrollable="true" bounds="[42,706][1038,1163]"/><node class="android.widget.EditText" enabled="true" scrollable="true" bounds="[0,1163][1080,2000]"/></node></hierarchy>')
        x,y,xx,yy=scroll_gesture(root,1080,2400)
        self.assertEqual(x,xx);self.assertTrue(42<x<1038)
        self.assertTrue(706<yy<y<1163)
        self.assertEqual(scroll_gesture(root,1080,2400,True),(x,yy,x,y))
    def test_scroll_clips_to_visible_ancestor(self):
        root=ET.fromstring('<hierarchy><node bounds="[0,100][500,600]"><node enabled="true" scrollable="true" bounds="[0,0][500,1000]"/></node></hierarchy>')
        _,y,_,yy=scroll_gesture(root,500,1000)
        self.assertTrue(100<yy<y<600)
    def root(self):
        return ET.fromstring("""<hierarchy>
          <node text="Чат" enabled="true" clickable="false" focusable="false"/>
          <node enabled="true" clickable="true" bounds="[1,2][3,4]"><node text="Чат" enabled="true"/></node>
          <node enabled="false" clickable="true"><node text="Отправить" enabled="true"/></node>
          <node enabled="true" clickable="true" bounds="[4,5][6,7]"><node text="Отправить" enabled="true"/></node>
          <node enabled="true" class="android.widget.EditText" focused="true" text="qa_unrelated"/>
        </hierarchy>""")
    def test_action_skips_heading_and_disabled_parent(self):
        root=self.root()
        self.assertEqual(find_node(root,'Чат',True).get('bounds'),'[1,2][3,4]')
        self.assertEqual(find_node(root,'Отправить',True).get('bounds'),'[4,5][6,7]')
        root.remove(root.findall('node')[3])
        self.assertIsNone(find_node(root,'Отправить',True))
    def test_clipped_parent_is_not_a_safe_tap_even_when_its_label_is_visible(self):
        root=ET.fromstring('<hierarchy><node bounds="[0,0][100,100]">\n          <node clickable="true" enabled="true" bounds="[0,60][100,120]">\n            <node text="Настройки" enabled="true" bounds="[10,70][90,90]"/>\n          </node></node></hierarchy>')
        self.assertIsNotNone(find_node(root,'Настройки'))
        self.assertIsNone(find_node(root,'Настройки',True))
        root.find('node').set('bounds','[0,0][100,119]')
        self.assertIsNotNone(find_node(root,'Настройки',True))
        root.find('node').set('bounds','[0,0][100,130]')
        self.assertIsNotNone(find_node(root,'Настройки',True))
    def test_report_substring_never_changes_default_exact_action_matching(self):
        root=ET.fromstring('<hierarchy><node text="Remnawave 2.8.1. Снимок устарел."/></hierarchy>')
        self.assertIsNone(find_node(root,'Remnawave 2.8.1.'))
        self.assertIsNotNone(find_node(root,'Remnawave 2.8.1.',contains=True))
        self.assertIsNone(find_node(root,'не проверены',contains=True))
    def test_editor_requires_exact_focus_and_text(self):
        root=self.root()
        self.assertIsNotNone(focused_editor(root,'qa_unrelated'))
        self.assertIsNone(focused_editor(root,'qa_other'))
        root.findall('node')[-1].set('focused','false')
        self.assertIsNone(focused_editor(root))

if __name__=='__main__':unittest.main()
