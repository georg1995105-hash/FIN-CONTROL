"""Resolve the enabled control behind a Compose accessibility text node."""
import re


def keyboard_input_visible(raw):
    """An IME window can be shown while the actual input view is suppressed."""
    text=raw.decode(errors='replace') if isinstance(raw,bytes) else raw
    return all(re.search(r'^\s*'+name+r'=true(?:\s|$)',text,re.M) is not None
               for name in ('mInputShown','mIsInputViewShown'))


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


def scroll_gesture(root,width,height,reverse=False):
    """Swipe inside a visible scrolling container, outside the fixed composer."""
    parents={child:parent for parent in root.iter() for child in parent}
    def bounds(node):
        value=node.get('bounds','')
        return tuple(map(int,re.findall(r'-?\d+',value))) if re.fullmatch(r'\[-?\d+,-?\d+\]\[-?\d+,-?\d+\]',value) else None
    choices=[]
    for node in root.iter('node'):
        if node.get('scrollable')!='true' or node.get('enabled')!='true' or node.get('class')=='android.widget.EditText':continue
        area=bounds(node)
        if area is None:continue
        x1,y1,x2,y2=area
        parent=parents.get(node)
        while parent is not None:
            clip=bounds(parent)
            if clip is not None:
                a,b,c,d=clip;x1=max(x1,a);y1=max(y1,b);x2=min(x2,c);y2=min(y2,d)
            parent=parents.get(parent)
        x1=max(0,x1);y1=max(0,y1);x2=min(width,x2);y2=min(height,y2)
        if x2-x1>=40 and y2-y1>=80:choices.append((x1,y1,x2,y2))
    x1,y1,x2,y2=max(choices,key=lambda b:(b[2]-b[0])*(b[3]-b[1])) if choices else (0,0,width,height)
    x=int(x1+(x2-x1)*.6)
    top=int(y1+(y2-y1)*.22);bottom=int(y1+(y2-y1)*.78)
    return (x,top,x,bottom) if reverse else (x,bottom,x,top)
