"""Resolve the enabled control behind a Compose accessibility text node."""
def find_node(root,text,actionable=False):
    parents={child:parent for parent in root.iter() for child in parent}
    for node in root.iter('node'):
        if node.get('text')!=text and node.get('content-desc')!=text:
            continue
        if not actionable:return node
        candidate=node
        while candidate is not None and candidate.tag=='node':
            if candidate.get('enabled')!='true':
                break
            if candidate.get('clickable')=='true' or candidate.get('focusable')=='true':
                return candidate
            candidate=parents.get(candidate)
    return None

def focused_editor(root,value=None):
    for node in root.iter('node'):
        if (node.get('class')=='android.widget.EditText' and node.get('focused')=='true'
                and node.get('enabled')=='true' and (value is None or node.get('text')==value)):
            return node
    return None
