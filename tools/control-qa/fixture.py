"""Synthetic v1 contract fixture only; no real services or credentials."""
import datetime as dt
import hmac
import hashlib
import json
import secrets
import ssl
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# 58 synthetic profiles across 10 models, matching the size (not access) of the real catalog.
CHAT_MODELS=['codex:fixture-%02d/%s'%(i,effort) for i in range(1,11)
             for effort in ('low','medium','high','xhigh','max','ultra')[:6 if i<=8 else 5]]

def add_event(task,state):
    events=task.setdefault('events',[])
    events.append({'seq':len(events)+1,'state':state,'at':time.time()})

def advance_tasks(tasks,now,codex_allowed=True):
    # Match the real journal: completed transitions persist, active tasks first,
    # then most recently updated. Do not return private fixture timing fields.
    for task in tasks.values():
        if task['state']=='queued' and str(task.get('model','')).startswith('codex:') and not codex_allowed:
            continue
        if task['state'] in ('queued','running') and now>=task['due']:
            if task['state']=='queued':
                add_event(task,'running')
                add_event(task,'dispatch_started')
            result='Тестовый ответ' if task['kind']=='chat' else 'Диагностика выполнена без изменений'
            if task['title']=='qa_long_answer':result='LONG_START '+('я'*6000)+' LONG_END'
            if task['title']=='qa_unrelated':
                result='**Формат ответа**\n```kotlin\nprintln(42)\n```'
            task.update(state='succeeded',result=result,updated=now)
            add_event(task,'succeeded')

def task_record(task):
    return {k:v for k,v in task.items() if k not in ('due','updated','events')}

def recent_tasks(tasks):
    return [task_record(t) for t in sorted(tasks.values(),key=lambda t:(t['state'] not in ('queued','running','paused'),-t['updated'],t['id']))[:40]]

def terminal_history(tasks,kind,before):
    if kind not in ('chat','diagnose'):raise ValueError('Invalid kind')
    rows=sorted((t for t in tasks.values() if t['kind']==kind and t['state'] in ('succeeded','failed','needs_review','cancelled')),key=lambda t:(-t['updated'],t['id']))
    if before is not None:
        index=next((i for i,t in enumerate(rows) if t['id']==before),None)
        if index is None:raise ValueError('Invalid cursor')
        rows=rows[index+1:]
    page=rows[:40]
    return {'tasks':[task_record(t) for t in page],'has_more':len(rows)>40,'next_before':page[-1]['id'] if len(rows)>40 else None}

def work_projection(server,long_development=False):
    rows=[]
    for task in recent_tasks(server.tasks):
        rows.append({'request_id':task['id'],'journal_instance':server.instance_id,
            'kind':task['kind'],'origin':'owner','title':task['title'],
            'state':task['state'],'phase':task['state'],'profile':task.get('model'),
            'updated_at':None,'evidence':[],'provider_usage':None})
    for ident,run in server.quick_runs.items():
        action=server.quick_actions.get(run['action_id'],{})
        rows.append({'request_id':ident,'journal_instance':server.instance_id,
            'kind':'quick_action','origin':'owner','title':action.get('title','Удалённое действие'),
            'state':run['state'],'phase':run['state'],'profile':None,'updated_at':None,
            'evidence':[],'provider_usage':None})
    for ident,job in server.development_jobs.items():
        text=server.development_requests[ident]['request']
        if not long_development and len(text)>4000:text=text[:3500]+' [Сокращённый просмотр; полный текст сохранён]'
        publication=job.get('publication')
        phase=(publication.get('ci') or publication['state']) if publication and job['state']=='prepared' else job['state']
        rows.append({'request_id':ident,'journal_instance':server.instance_id,'kind':'development',
            'origin':'owner','title':text,'state':job['state'],'phase':phase,
            'profile':server.development_requests[ident]['profile'],'updated_at':None,
            'evidence':([{'kind':'candidate','sha':job['commit']}] if job.get('commit') else [])+
                       ([{'kind':'publication',**publication}] if publication else []),'provider_usage':None})
    revision=hashlib.sha256(json.dumps(rows,sort_keys=True).encode()).hexdigest()
    return {'schema_version':1,'journal_instance':server.instance_id,'revision':revision,
            'restore_pending':False,'tasks':rows[:64],'has_more':len(rows)>64}


class Fixture(ThreadingHTTPServer):
    daemon_threads=True
    def __init__(self,cert,key,*,prefix=''):
        super().__init__(('127.0.0.1',38443),Handler)
        self.prefix=prefix
        self.dialogs_enabled=False;self.dialog_meta={};self.dialog_changes={};self.dialog_change_ids=[];self.fail_dialog_ack_once=False
        self.work_enabled=False;self.lock=threading.Lock();self.code=None;self.token=None;self.tasks={};self.instance_id=str(uuid.uuid4());self.online=True;self.drop_once=False
        self.development_enabled=False;self.development_extended=True;self.development_jobs={};self.development_requests={};self.development_cancels=[];self.development_ci_stops=[]
        self.codex_allowed=False;self.long_inputs_enabled=False;self.requests=[];self.builtins_enabled=False
        self.status_hold=None
        self.large_source_catalog=False
        self.chat_models=list(CHAT_MODELS)
        self.projects=[{'id':'fixture','name':'Тестовый проект','repository':'qa/project'}]
        self.decisions={}
        self.fail_decision_history_once=False
        self.autopilot_enabled=False;self.autopilot_feature=False;self.autopilot_revision=0
        self.autopilot_changes={};self.autopilot_events=[];self.fail_autopilot_ack_once=False
        self.panel_feature=False;self.advanced_quick=False;self.quick_order=[];self.layout_revision=0;self.layout_changes={}
        self.quick_actions={}
        self.quick_runs={}
        self.quick_save_ids=[]
        self.fail_save_ack_once=False
        self.fail_catalog_after_save_once=False
        self.fail_history_after_run_once=False
        tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.minimum_version=ssl.TLSVersion.TLSv1_2
        tls.load_cert_chain(cert,key)
        self.socket=tls.wrap_socket(self.socket,server_side=True)
    def automation(self):
        # Synthetic contract fixture. This does not run a real repair.
        return {'instance_id':self.instance_id,'state':'on' if self.autopilot_enabled else 'off',
            'enabled':self.autopilot_enabled,'revision':self.autopilot_revision,'executor_ready':True,'can_enable':True,
            'observed_at':time.time(),'reason':None,
            'policy':{'id':'control-api-recovery-v1','sha256':'a'*64,'version':1,'runbook':'control-api-restart',
                'target':'phantom-control-api.service','scope':'control-api','source_sha':'b'*40,'acceptance_sha256':'c'*64,
                'permissions':['restart:phantom-control-api.service'],'max_repairs_per_6h':1}}
    def issue(self):
        with self.lock:
            self.code=secrets.token_urlsafe(32)
            return self.code

    def builtins(self):
        available={'health','vpn','panel'}
        rows=(('monitor','MONITOR',['health']),('fix_all','Исправить всё',[]),
            ('panel','Анализ панели',['panel']),('vpn','Анализ VPN',['vpn']),
            ('store','Анализ магазина и бота',['store']),('backups','Бэкапы',['backups']))
        return [{'id':str(uuid.uuid5(uuid.NAMESPACE_URL,'phantom-control:builtin:v1:'+key)),
            'key':key,'version':1,'title':title,'steps':steps,'available':bool(steps) and all(s in available for s in steps),
            'reason':'reviewed_executor_not_available' if key=='fix_all' else
                None if all(s in available for s in steps) else 'source_not_configured'} for key,title,steps in rows]

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*a):pass
    def parse_request(self):
        if not super().parse_request():
            return False
        prefix=self.server.prefix
        if not self.path.startswith(prefix+'/v1/'):
            self.respond(404,{})
            return False
        self.path=self.path[len(prefix):]
        return True
    def respond(self,status,payload):
        # Endpoint/status metadata only: no session code, token, request body,
        # or TLS secrets are retained in uploaded lab diagnostics.
        self.server.requests.append({'method':self.command,'path':self.path,'status':status})
        b=json.dumps(payload,ensure_ascii=False).encode()
        self.send_response(status);self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(b)));self.end_headers();self.wfile.write(b)
    def authorized(self):
        token=self.server.token
        return token is not None and hmac.compare_digest(self.headers.get('Authorization',''),'Bearer '+token)
    def do_GET(self):
        # Hold only an authenticated lab status response, without taking the
        # fixture lock while the native layout is inspected during an actual poll.
        with self.server.lock:
            hold=self.server.status_hold if self.path=='/v1/status' and self.server.online and self.authorized() else None
        if hold is not None:
            hold[0].set()
            hold[1].wait(12)
            hold[2].set()
        with self.server.lock:
            if not self.server.online:return self.respond(503,{})
            if not self.authorized():return self.respond(401,{'error':'Unauthorized'})
            if self.path=='/v1/actions':
                if self.server.fail_catalog_after_save_once:
                    self.server.fail_catalog_after_save_once=False
                    return self.respond(503,{'error':'Synthetic catalog refresh failure'})
                panel=self.server.panel_feature and self.headers.get('X-Phantom-Quick-Steps')=='4'
                advanced=self.server.advanced_quick and (panel or self.headers.get('X-Phantom-Quick-Steps')=='3')
                extended=advanced or self.headers.get('X-Phantom-Quick-Steps')=='2'
                steps=[{'id':'health','title':'Состояние сервисов'},
                       {'id':'quota','title':'Квоты ChatGPT'},
                       {'id':'projects','title':'Проекты'}]
                if extended:steps.append({'id':'vpn','title':'Проверка VPN'})
                if panel:steps.append({'id':'panel','title':'Анализ панели'})
                return self.respond(200, {
                    'instance_id':self.server.instance_id,
                    **({'builtins':self.server.builtins()} if self.server.builtins_enabled and panel else {}),
                    'edit_supported':extended,
                    **({'schema_version':4 if panel else 3,'limits':{'actions':64,'steps':5 if panel else 4},
                        'order':self.server.quick_order,'layout_revision':self.server.layout_revision,
                        'analysis_profiles':['codex:fixture-01/ultra'],
                        'scopes':{'control':['health','quota','projects','vpn'],'vpn':['vpn'],'projects':['projects'],**({'panel':['panel']} if panel else {})}}
                        if advanced else {}),
                    'steps':steps,
                    'actions':[{'id':k,**v} for k,v in self.server.quick_actions.items()]
                })
            if self.path=='/v1/projects':
                return self.respond(200,{'instance_id':self.server.instance_id,'projects':self.server.projects})
            if self.path=='/v1/projects/development' and self.server.development_enabled:
                paths=['src/file'+str(n)+'.kt' for n in range(7)]
                if self.server.large_source_catalog:paths+=['src/nested/file'+str(n)+'.kt' for n in range(7,40)]
                scope=self.headers.get('X-Phantom-Development-Sources')=='1'
                return self.respond(200,{'instance_id':self.server.instance_id,
                    'limits':{'version':2,'request_chars':4000,'source_paths':30,'prompt_bytes':131072},
                    **({'scope_limits':{'version':1,'catalog_paths':128}} if scope else {}),
                    **({'extended_limits':{'version':3,'request_chars':16384,'request_wire_bytes':32768,
                         'source_paths':30,'prompt_bytes':131072}} if self.server.development_extended else {}),
                    'projects':[{'id':'fixture','base':'a'*40,'paths':paths if scope else paths[:30],'paths_total':len(paths)}]})
            if self.path=='/v1/projects/development/jobs' and self.server.development_enabled:
                return self.respond(200,{'instance_id':self.server.instance_id,
                    'jobs':list(self.server.development_jobs.values())})
            if self.path=='/v1/status':
                status={'version':1,'observed_at':dt.datetime.now(dt.timezone.utc).isoformat(),'autopilot':'disabled','instance_id':self.server.instance_id,'features':['chat_parent','cancel_queued','pause_queued','durable_outbox_v1','task_lookup_v1','task_events_v1','assessment_v1','task_history_v1','codex_usage_v1','project_memory_v1','quick_actions_v1'],'codexUsage':{'observedAt':int(dt.datetime.now(dt.timezone.utc).timestamp()),'ordinaryUsageAllowed':self.server.codex_allowed,'windows':{'primary':{'usedPercent':54,'windowDurationMins':300,'resetsAt':None}}},'assessment':{'state':'confirmed_faults','coverage_complete':True,'counts':{'ok':0,'degraded':0,'failed':1,'unknown':0},'findings':[{'name':'Тест платежей','state':'failed','next_step':'investigate_cause'}],'mode':'read_only','repair_allowed':False},'services':[{'name':'Тест платежей','state':'failed','detail':'Синтетический отказ'}],'capabilities':[{'kind':'diagnose','models':['local-readonly']},{'kind':'chat','models':self.server.chat_models}]}
                if self.server.long_inputs_enabled:status['features'].append('long_inputs_v1')
                if self.server.builtins_enabled:status['features'].append('quick_builtins_v1')
                if self.server.autopilot_feature:
                    status['features'].append('autopilot_v1');status['automation']=self.server.automation()
                    status['autopilot']='enabled' if self.server.autopilot_enabled else 'disabled'
                if self.server.advanced_quick:status['features'].append('quick_actions_v3')
                if self.server.panel_feature:status['features'].append('quick_actions_v4')
                if self.server.dialogs_enabled:status['features'].append('conversation_index_v1')
                if self.server.development_enabled:
                    status['features'].extend(('project_development_v1','development_cancel_v1','development_ci_repair_v1'))
                    if self.server.development_extended:status['features'].append('development_long_inputs_v1')
                if self.server.work_enabled:
                    status['features'].append('task_envelope_v1')
                    status['work']=work_projection(self.server,self.headers.get('X-Phantom-Long-Development')=='1')
                return self.respond(200,status)
            if self.path=='/v1/tasks':
                advance_tasks(self.server.tasks,time.monotonic(),self.server.codex_allowed)
                return self.respond(200,{'tasks':recent_tasks(self.server.tasks),'instance_id':self.server.instance_id})
            return self.respond(404,{})
    def do_POST(self):
        try:
            n=int(self.headers.get('Content-Length','0'));assert 0<n<=65536
            b=json.loads(self.rfile.read(n));assert isinstance(b,dict)
        except (ValueError,TypeError,AssertionError):return self.respond(400,{})
        with self.server.lock:
            if not self.server.online:return self.respond(503,{})
            if self.path=='/v1/session':
                if self.server.code is None or b!={'code':self.server.code}:return self.respond(401,{})
                self.server.code=None;self.server.token=secrets.token_urlsafe(32)
                return self.respond(200,{'token':self.server.token,'expires_in':43200})
            if not self.authorized():return self.respond(401,{})
            if self.path in ('/v1/autopilot/switch','/v1/autopilot/events'):
                if not self.server.autopilot_feature:return self.respond(404,{})
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                if self.path.endswith('/events'):
                    events=[event for event in self.server.autopilot_events if event['seq']>b['after']]
                    return self.respond(200,{'instance_id':self.server.instance_id,'events':events[:64],
                        'next_after':events[:64][-1]['seq'] if events else b['after'],'has_more':len(events)>64})
                prior=self.server.autopilot_changes.get(b['request_id'])
                if prior:
                    if prior['body']!=b:return self.respond(409,{})
                    return self.respond(200,prior['result'])
                if b['revision']!=self.server.autopilot_revision or b['policy_sha256']!='a'*64:return self.respond(409,{})
                self.server.autopilot_revision+=1;self.server.autopilot_enabled=b['enabled']
                result={**b,'revision':self.server.autopilot_revision}
                self.server.autopilot_changes[b['request_id']]={'body':b,'result':result}
                self.server.autopilot_events.append({'seq':len(self.server.autopilot_events)+1,
                    'request_id':b['request_id'],'phase':'enabled' if b['enabled'] else 'disabled',
                    'at':time.time(),'detail':'owner_switch'})
                if self.server.fail_autopilot_ack_once:
                    self.server.fail_autopilot_ack_once=False
                    return self.respond(503,{'error':'Synthetic lost autopilot acknowledgement'})
                return self.respond(200,result)
            if self.path.startswith('/v1/dialogs/'):
                if not self.server.dialogs_enabled:return self.respond(404,{})
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                operation=self.path.rsplit('/',1)[1]
                groups={}
                for task in self.server.tasks.values():
                    if task['kind']!='chat':continue
                    root=task
                    while root.get('parent_id'):root=self.server.tasks[root['parent_id']]
                    groups.setdefault(root['id'],[]).append(task)
                    self.server.dialog_meta.setdefault(root['id'],{'title':root['title'][:160],'revision':0,'hidden':False})
                if operation=='list':
                    rows=[]
                    for root,tasks in reversed(list(groups.items())):
                        meta=self.server.dialog_meta[root]
                        if meta['hidden'] or b['query'].casefold() not in meta['title'].casefold():continue
                        rows.append({'root_id':root,'title':meta['title'],'revision':meta['revision'],
                            'updated':time.time(),'last_task_id':tasks[-1]['id'],'message_count':len(tasks),'state':tasks[-1]['state']})
                    return self.respond(200,{'instance_id':self.server.instance_id,'dialogs':rows[:40],'has_more':False,'next_before':None})
                if operation=='messages':
                    rows=list(reversed(groups.get(b['root_id'],[])))
                    if b['before'] is not None:
                        cursor=next((i for i,t in enumerate(rows) if t['id']==b['before']),None)
                        if cursor is None:return self.respond(400,{})
                        rows=rows[cursor+1:]
                    return self.respond(200,{'instance_id':self.server.instance_id,'root_id':b['root_id'],
                        'tasks':[task_record(t) for t in rows[:40]],'has_more':len(rows)>40,
                        'next_before':rows[39]['id'] if len(rows)>40 else None})
                prior=self.server.dialog_changes.get(b.get('request_id'))
                if prior:
                    if prior['body']!=b or prior['operation']!=operation:return self.respond(409,{})
                    self.server.dialog_change_ids.append(b['request_id'])
                    return self.respond(200,prior['result'])
                meta=self.server.dialog_meta.get(b.get('root_id'))
                if not meta or meta['revision']!=b.get('revision'):return self.respond(409,{})
                if operation=='rename':meta['title']=b['title'].strip()
                elif operation=='archive':meta['hidden']=True
                else:return self.respond(404,{})
                meta['revision']+=1
                result={'root_id':b['root_id'],**meta}
                self.server.dialog_changes[b['request_id']]={'body':b,'operation':operation,'result':result.copy()}
                self.server.dialog_change_ids.append(b['request_id'])
                if self.server.fail_dialog_ack_once:
                    self.server.fail_dialog_ack_once=False
                    return self.respond(503,{})
                return self.respond(200,result)
            if self.path.startswith('/v1/actions/'):
                operation=self.path.split('/')[-1]
                if operation not in ('save','delete','run','history','layout','result'):
                    return self.respond(404,{})
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                def projected_run(ident,run):
                    analysis=run.get('analysis')
                    if analysis:
                        task=self.server.tasks[analysis['id']]
                        analysis={key:task[key] for key in ('id','state','result')}
                        run.update(analysis=analysis,state=task['state'])
                    return {'id':ident,'state':run['state'],'report':run['report'],'analysis':analysis,
                            'analysis_status':'requested' if analysis else 'not_requested','replayed':True}
                if operation=='layout':
                    if not self.server.advanced_quick:return self.respond(404,{})
                    prior=self.server.layout_changes.get(b['request_id'])
                    if prior:
                        if prior['body']!=b:return self.respond(409,{})
                        return self.respond(200,prior['result'])
                    if b['revision']!=self.server.layout_revision or set(b['order'])!=set(self.server.quick_actions):return self.respond(409,{})
                    self.server.quick_order=b['order'];self.server.layout_revision+=1
                    result={'instance_id':self.server.instance_id,'request_id':b['request_id'],'revision':self.server.layout_revision}
                    self.server.layout_changes[b['request_id']]={'body':b,'result':result}
                    return self.respond(200,result)
                if operation=='result':
                    run=self.server.quick_runs.get(b.get('id'))
                    if run is None:return self.respond(400,{})
                    return self.respond(200,projected_run(b['id'],run))
                if operation=='history':
                    if set(b)!={'instance_id'}:return self.respond(400,{})
                    if self.server.fail_history_after_run_once:
                        self.server.fail_history_after_run_once=False
                        return self.respond(503,{'error':'Synthetic history refresh failure'})
                    return self.respond(200,{
                        'instance_id':self.server.instance_id,
                        'runs':[{'id':k,'action_id':v['action_id'],**{field:value for field,value in projected_run(k,v).items() if field in ('state','analysis')}}
                                for k,v in reversed(list(self.server.quick_runs.items()))][:40]})
                try:ident=str(uuid.UUID(b['id']))
                except (ValueError,TypeError,KeyError):return self.respond(400,{})
                if ident!=b['id']:return self.respond(400,{})
                if operation=='save':
                    keys={'instance_id','id','title','steps'}
                    if set(b) not in (keys,keys|{'revision'},keys|{'settings'},keys|{'revision','settings'}):return self.respond(400,{})
                    title=b['title'];steps=b['steps']
                    if (not isinstance(title,str) or not 1<=len(title.strip())<=80
                            or not isinstance(steps,list) or not 1<=len(steps)<=4
                            or len(set(steps))!=len(steps)
                            or any(step not in (('health','quota','projects','vpn','panel') if self.server.panel_feature else ('health','quota','projects','vpn')) for step in steps)):
                        return self.respond(400,{})
                    data={'title':title.strip(),'steps':steps}
                    if 'settings' in b:data['settings']=b['settings']
                    prior=self.server.quick_actions.get(ident)
                    revision=b.get('revision')
                    if prior is not None:
                        current=prior['revision']
                        matches=all(prior[key]==value for key,value in data.items())
                        if revision==current and not matches:
                            self.server.quick_actions[ident]={**data,'revision':current+1}
                        elif not matches or (revision is None and current!=0) or (
                                revision is not None and revision not in (current,current-1)):
                            return self.respond(409,{})
                    if prior is None:
                        if revision is not None:return self.respond(409,{})
                        if len(self.server.quick_actions)>=12:return self.respond(400,{})
                        self.server.quick_actions[ident]={**data,'revision':0}
                        self.server.quick_order.append(ident);self.server.layout_revision+=1
                    self.server.quick_save_ids.append(ident)
                    if self.server.fail_save_ack_once:
                        self.server.fail_save_ack_once=False
                        return self.respond(503,{'error':'Synthetic lost save acknowledgement'})
                    return self.respond(200,{'id':ident,'saved':True})
                if operation=='delete':
                    if set(b)!={'instance_id','id'}:return self.respond(400,{})
                    deleted=self.server.quick_actions.pop(ident,None) is not None
                    if deleted:
                        self.server.quick_order=[key for key in self.server.quick_order if key!=ident];self.server.layout_revision+=1
                    return self.respond(200,{'id':ident,'deleted':deleted})
                if set(b) not in ({'instance_id','id','action_id'},{'instance_id','id','action_id','revision'}):return self.respond(400,{})
                action_id=b['action_id']
                action=self.server.quick_actions.get(action_id)
                if action is None and self.server.builtins_enabled:
                    builtin=next((item for item in self.server.builtins() if item['id']==action_id),None)
                    if builtin and builtin['available'] and b.get('revision')==0:
                        action={**builtin,'revision':0,'settings':{'mode':'no_ai'}}
                prior=self.server.quick_runs.get(ident)
                if prior is not None:
                    if prior['action_id']!=action_id:return self.respond(409,{})
                    return self.respond(200,projected_run(ident,prior))
                if action is None:return self.respond(400,{})
                results=[]
                for step in action['steps']:
                    payload={
                        'health':{'observed_at':dt.datetime.now(dt.timezone.utc).isoformat(),
                                  'fresh':True,'state':'confirmed_faults',
                                  'counts':{'ok':0,'degraded':0,'failed':1,'unknown':0},
                                  'services':[{'name':'Тест платежей','state':'failed'}]},
                        'quota':{'windows':{'primary':{'usedPercent':54}}},
                        'panel':{'version':'2.8.1','fresh':True,'state':'insufficient_evidence',
                            'counts':{'nodes':6,'connected_nodes':6,'hosts':45,'profiles':8,'inbounds':14},
                            'coverage':dict.fromkeys(('metadata','health','nodes','hosts','profiles'),'verified'),
                            'findings':[{'code':'missing_rule_outbound','count':1,'severity':'degraded'}],
                            'profile_references':{'scope':'static-profile-references','state':'verified',
                                'counts':{'profiles':8,'outbounds':32,'routing_rules':76,'balancers':0,'dialer_edges':0,'transport_blocks':14},
                                'findings':{'missing_rule_outbound':1},'missing':[]},
                            'config_changes':{'state':'reviewed_baseline_missing','count':None}},
                        'projects':{'projects':self.server.projects},
                        'vpn':{'fresh':True,'state':'unknown',
                               'counts':{'ok':0,'degraded':0,'failed':0,'unknown':1},
                               'native_probe':{'version':1,'scope':'native_test_account_client_cycle',
                                   'profiles_total':16,'profiles_ok':16,'fresh':True,'transfer':'verified'},
                               'services':[{'name':'Тест VPN','state':'unknown'}]}
                    }[step]
                    results.append({'step':step,'state':'succeeded','data':payload})
                run={'action_id':action_id,'state':'succeeded','report':results}
                if action.get('settings',{}).get('mode')=='analysis':
                    if b.get('revision')!=action['revision']:return self.respond(409,{})
                    task_id=str(uuid.uuid5(uuid.UUID(ident),'analysis-fixture'))
                    task={'id':task_id,'kind':'chat','model':action['settings']['profile'],'parent_id':None,
                          'title':'Анализ: '+action['title'],'state':'running','result':'','due':time.monotonic()+2,'updated':time.monotonic()}
                    for event in ('queued','running','dispatch_started'):add_event(task,event)
                    self.server.tasks[task_id]=task
                    run['analysis']={key:task[key] for key in ('id','state','result')}
                self.server.quick_runs[ident]=run
                return self.respond(200,{**projected_run(ident,run),'replayed':False})
            if self.path=='/v1/projects/development/cancel' and self.server.development_enabled:
                if set(b) not in ({'id','instance_id'},{'id','instance_id','scope'}) or b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                job=self.server.development_jobs.get(b['id'])
                if b.get('scope')=='ci_repair' and job is not None and job['state']=='prepared' and job.get('publication',{}).get('state')=='draft_pr':
                    job['cancel_requested']=True;self.server.development_ci_stops.append(b['id'])
                    return self.respond(200,{key:job[key] for key in ('id','state','commit','cancel_requested')})
                if b.get('scope') not in (None,'ci_repair'):return self.respond(400,{})
                if job is None or job['state'] not in ('queued','running','cancelled'):return self.respond(409,{})
                self.server.development_cancels.append(b['id'])
                if job['state']=='queued':job['state']='cancelled'
                job['cancel_requested']=True
                return self.respond(200,{key:job[key] for key in ('id','state','commit','cancel_requested')})
            if self.path=='/v1/projects/development/jobs' and self.server.development_enabled:
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                ident=b.get('request_id')
                if not isinstance(ident,str):return self.respond(400,{})
                old=self.server.development_requests.get(ident)
                if old is not None:
                    if old!=b:return self.respond(409,{})
                else:
                    if (b.get('project_id')!='fixture' or b.get('base')!='a'*40 or
                            b.get('profile') not in self.server.chat_models or
                            not isinstance(b.get('request'),str) or not b['request'].strip() or
                            len(b['request'])>(16384 if self.server.development_extended else 4000) or
                            len(json.dumps(b['request'],ensure_ascii=False).encode())>32768 or
                            b.get('paths')!=['src/file'+str(n)+'.kt' for n in range(7)]):return self.respond(400,{})
                    self.server.development_requests[ident]=b
                    self.server.development_jobs[ident]={'id':ident,'state':'prepared','commit':'b'*40,
                        'publication':{'state':'draft_pr','url':'https://github.com/fixture/project/pull/1','ci':'passed'}}
                return self.respond(200,{key:self.server.development_jobs[ident][key] for key in ('id','state','commit')})
            if self.path in ('/v1/projects/history','/v1/projects/decisions'):
                if b.get('project_id')!='fixture' or b.get('instance_id')!=self.server.instance_id:
                    return self.respond(409,{})
                scope={k:b[k] for k in ('instance_id','project_id')}
                if self.path.endswith('/history'):
                    if self.server.fail_decision_history_once:
                        self.server.fail_decision_history_once=False
                        return self.respond(503,{'error':'Synthetic post-ack history failure'})
                    return self.respond(200,{**scope,'next_before':None,'decisions':list(self.server.decisions.values())[::-1]})
                entry={k:b[k] for k in ('request_id','title','detail','revision')}
                prior=self.server.decisions.get(b['request_id'])
                if prior is not None and any(prior[k]!=v for k,v in entry.items()):
                    return self.respond(409,{})
                if prior is None:
                    entry.update(seq=len(self.server.decisions)+1,created_at=int(time.time()))
                    self.server.decisions[b['request_id']]=entry
                return self.respond(200,{**scope,'request_id':b['request_id']})
            advance_tasks(self.server.tasks,time.monotonic(),self.server.codex_allowed)
            if self.path=='/v1/session/revoke':
                self.server.token=None;return self.respond(200,{'revoked':True})
            if self.path=='/v1/tasks/lookup':
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                ids=b.get('ids')
                if not isinstance(ids,list) or not 1<=len(ids)<=20:return self.respond(400,{})
                return self.respond(200,{'tasks':[task_record(self.server.tasks[i]) for i in ids if i in self.server.tasks],'instance_id':self.server.instance_id})
            if self.path=='/v1/tasks/history':
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                if set(b)!={'kind','before','instance_id'}:return self.respond(400,{})
                try:page=terminal_history(self.server.tasks,b['kind'],b['before'])
                except ValueError:return self.respond(400,{})
                return self.respond(200,{'instance_id':self.server.instance_id,**page})
            if self.path=='/v1/tasks/events':
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                task=self.server.tasks.get(b.get('id'))
                after=b.get('after')
                if not task or type(after) is not int or after<0:return self.respond(400,{})
                events=[e for e in task['events'] if e['seq']>after]
                page=events[:64]
                return self.respond(200,{'instance_id':self.server.instance_id,'id':task['id'],'state':task['state'],'events':page,'next_after':page[-1]['seq'] if page else after,'has_more':len(events)>64})
            if self.path=='/v1/tasks/cancel':
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                task=self.server.tasks.get(b.get('id'))
                if not task or task['state'] not in ('queued','paused','cancelled'):return self.respond(409,{})
                if task['state']!='cancelled':
                    task.update(state='cancelled',result='Cancelled before execution.',updated=time.monotonic())
                    add_event(task,'cancelled')
                return self.respond(200,{'state':'cancelled'})
            if self.path in ('/v1/tasks/pause','/v1/tasks/resume'):
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                task=self.server.tasks.get(b.get('id'))
                if not task or task['state'] not in ('queued','paused'):return self.respond(409,{})
                target='paused' if self.path.endswith('/pause') else 'queued'
                if task['state']!=target:
                    task.update(state=target,updated=time.monotonic())
                    add_event(task,target)
                return self.respond(200,{'state':task['state']})
            if self.path=='/v1/tasks':
                required={'request_id','kind','model','title'}
                if not required<=set(b) or set(b)-required-{'parent_id','instance_id'}:return self.respond(400,{})
                if b.get('instance_id')!=self.server.instance_id:return self.respond(409,{})
                caps={'diagnose':['local-readonly'],'chat':self.server.chat_models}
                if b['model'] not in caps.get(b['kind'],[]):return self.respond(400,{})
                parent=b.get('parent_id')
                if parent is not None:
                    previous=self.server.tasks.get(parent)
                    if b['kind']!='chat' or not previous or previous['kind']!='chat' or previous['state']!='succeeded':
                        return self.respond(400,{})
                ident=b['request_id'];manual_wait=b['title']=='qa_cancel'
                queued=manual_wait or (b['kind']=='chat' and b['model'].startswith('codex:') and not self.server.codex_allowed)
                task={'id':ident,'kind':b['kind'],'model':b['model'],'parent_id':parent,'state':'queued' if queued else 'running','title':b['title'],'result':'','due':time.monotonic()+(3600 if manual_wait else 2),'updated':time.monotonic()}
                old=self.server.tasks.get(ident)
                if old and any(old[k]!=task[k] for k in ('kind','model','parent_id','title')):return self.respond(409,{})
                if old is None:
                    add_event(task,'queued')
                    if not queued:
                        add_event(task,'running')
                        add_event(task,'dispatch_started')
                    self.server.tasks[ident]=task
                if self.server.drop_once:
                    self.server.drop_once=False
                    return self.respond(503,{}) # accepted but response uncertain
                return self.respond(200,{'id':ident})
            return self.respond(404,{})
