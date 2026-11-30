import unittest
from types import SimpleNamespace
from fixture import advance_tasks, recent_tasks, task_record, terminal_history,work_projection

def task(ident,state,updated,due):
    return dict(id=ident,kind='diagnose',title=ident,state=state,updated=updated,due=due,result='')

class FixtureTests(unittest.TestCase):
    def test_unpublished_development_states_do_not_require_a_pr_or_candidate(self):
        ident='00000000-0000-4000-8000-000000000001'
        server=SimpleNamespace(instance_id=ident,tasks={},quick_runs={},quick_actions={},
            development_requests={ident:{'request':'cancel fixture','profile':'codex:fixture-02/high'}},
            development_jobs={})
        previous=None
        for state in ('queued','running','cancelled','failed','needs_review'):
            server.development_jobs[ident]={'id':ident,'state':state,'commit':None}
            result=work_projection(server);row=result['tasks'][0]
            self.assertEqual(row['phase'],state);self.assertEqual(row['evidence'],[])
            self.assertNotEqual(result['revision'],previous);previous=result['revision']
        server.development_jobs[ident]={'id':ident,'state':'prepared','commit':'b'*40,
            'publication':{'state':'draft_pr','ci':'failed','ci_failure':'not_started'}}
        row=work_projection(server)['tasks'][0]
        self.assertEqual(row['phase'],'failed')
        self.assertEqual(row['evidence'][1]['ci_failure'],'not_started')

    def test_recovered_task_visible_before_old_history(self):
        rows={t['id']:t for t in [task('old','succeeded',1,1),task('cancelled','cancelled',3,20),task('recovered','running',4,5)]}
        self.assertEqual([r['id'] for r in recent_tasks(rows)],['recovered','cancelled','old'])
        advance_tasks(rows,6)
        self.assertEqual(rows['recovered']['state'],'succeeded')
        self.assertEqual([r['id'] for r in recent_tasks(rows)],['recovered','cancelled','old'])
        self.assertNotIn('due',task_record(rows['recovered']))
        self.assertNotIn('updated',task_record(rows['recovered']))
        self.assertEqual(rows['cancelled']['state'],'cancelled')
        advance_tasks(rows,10)
        self.assertEqual(rows['recovered']['updated'],6)
    def test_active_priority_and_bounded_history(self):
        rows={str(i):task(str(i),'succeeded',i,i) for i in range(50)}
        rows['paused']=task('paused','paused',0,1)
        advance_tasks(rows,100)
        self.assertEqual(len(recent_tasks(rows)),40)
        self.assertEqual(recent_tasks(rows)[0]['id'],'paused')
        self.assertEqual(rows['paused']['state'],'paused')

    def test_quota_deferral_does_not_block_independent_executor(self):
        codex=task('codex','queued',1,2)
        codex.update(kind='chat',model='codex:fixture-01/ultra')
        alternate=task('api','running',1,2)
        alternate.update(kind='chat',model='gpt-fixture/high')
        local=task('local','running',1,2)
        rows={t['id']:t for t in (codex,alternate,local)}
        advance_tasks(rows,3,False)
        self.assertEqual(codex['state'],'queued')
        self.assertNotIn('events',codex)
        self.assertEqual(alternate['state'],'succeeded')
        self.assertEqual(local['state'],'succeeded')
        advance_tasks(rows,4,True)
        self.assertEqual(codex['state'],'succeeded')
        self.assertEqual([e['state'] for e in codex['events']],['running','dispatch_started','succeeded'])

    def test_terminal_history_pagination(self):
        rows={str(i):task(str(i),'succeeded',i,i) for i in range(85)}
        rows['paused']=task('paused','paused',0,1)
        first=terminal_history(rows,'diagnose',None)
        second=terminal_history(rows,'diagnose',first['next_before'])
        third=terminal_history(rows,'diagnose',second['next_before'])
        self.assertEqual([r['id'] for r in first['tasks']+second['tasks']+third['tasks']],[str(i) for i in reversed(range(85))])
        self.assertTrue(first['has_more'])
        self.assertFalse(third['has_more'])
        self.assertIsNone(third['next_before'])
        with self.assertRaises(ValueError):terminal_history(rows,'diagnose','paused')

if __name__=='__main__':unittest.main()
