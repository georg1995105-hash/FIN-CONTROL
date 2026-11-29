"""Resolve the enabled control behind a Compose accessibility text node."""
import re


def fully_visible(node,parents):
    def rectangle(item):
        value=item.get('bounds','')
        if not re.fullmatch(r'\[-?\d+,-?\d+\]\[-?\d+,-?\d+\]',value):return None
        return tuple(map(int,re.findall(r'-?\d+',value)))
    bounds=rectangle(node)
    if bounds is None:return True
    x1,y1,x2,y2=bounds
    if x1>=x2 or y1>=y2:return False
    parent=parents.get(node)
    while parent is not None:
        clip=rectangle(parent)
        if clip is not None:
            a,b,c,d=clip
            # Compose rounds touch bounds and layout bounds separately.
            # A one-pixel edge difference is not a clipped control.
            if not (a-2<=x1<x2<=c+2 and b-2<=y1<y2<=d+2):return False
        parent=parents.get(parent)
    return True

def find_node(root,text,actionable=False,contains=False):
    parents={child:parent for parent in root.iter() for child in parent}
    for node in root.iter('node'):
        if not any(text in value if contains else value==text for value in (node.get('text',''),node.get('content-desc',''))):
            continue
        if not actionable:return node
        candidate=node
        while candidate is not None and candidate.tag=='node':
            if candidate.get('enabled')!='true':
                break
            if candidate.get('clickable')=='true' or candidate.get('focusable')=='true':
                if fully_visible(candidate,parents):return candidate
                break
            candidate=parents.get(candidate)
    return None

def focused_editor(root,value=None):
    for node in root.iter('node'):
        if (node.get('class')=='android.widget.EditText' and node.get('focused')=='true'
                and node.get('enabled')=='true' and (value is None or node.get('text')==value)):
            return node
    return None


def selected_destination(root,text):
    """Selection belongs to a Compose ancestor, not its Text label."""
    parents={child:parent for parent in root.iter() for child in parent}
    node=find_node(root,text)
    while node is not None:
        if node.get('selected')=='true':return True
        node=parents.get(node)
    return False
