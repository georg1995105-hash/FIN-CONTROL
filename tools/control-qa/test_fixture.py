import unittest
from fixture import advance_tasks, recent_tasks, task_record

def task(ident,state,updated,due):
    return dict(id=ident,kind='diagnose',title=ident,state=state,updated=updated,due=due,result='')

class FixtureTests(unittest.TestCase):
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

if __name__=='__main__':unittest.main()
