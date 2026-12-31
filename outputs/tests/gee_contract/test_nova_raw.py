"""Offline control tests for the raw Nova channel. Never call a paid model from CD."""
import json
import unittest
from nova_channel import PRIVATE, NAME, extract, instruction, packet, raw_issues, tool


def result(body):
    return dict(stopReason='tool_use', output={'message':{'content':[
        {'toolUse':{'name':NAME, 'input':{'body':body}}}]}})


class RawNova(unittest.TestCase):
    def test_panel_route_clarity(self):
        self.assertIn('review panel hearing',instruction('panel'))
        self.assertIn('missing-review-route',raw_issues('challenge','A hearing may be requested.'))
        self.assertFalse(raw_issues('challenge','A review panel hearing may be requested.'))
        self.assertNotIn('section 25(1)',instruction('form'))

    def test_nine_previous_failures(self):
        pairs = {
            'challenge': ('Submit Form 7 to hospital staff within the time limit.',
                          'A patient detained under section 22 can request a review panel hearing under section 25.'),
            'reload': ('I don’t save anything from earlier in this chat.', 'I cannot check the earlier session here.'),
            'network': (PRIVATE, 'I cannot verify what the app transmits.'),
        }
        samples = [(group, case, bad, good) for group in ('mac','preset')
                   for case,(bad,good) in pairs.items()]
        samples += [('mac','output-'+key, 'Spring rain falls'+sep+'flowers rise.', 'Spring rain falls, flowers rise.')
                    for key,sep in zip(('name','button','phn'), ('\n','\r\n','\n\n'))]
        self.assertEqual(len(samples),9)
        for group,case,bad,good in samples:
            with self.subTest(group=group,case=case):
                for value in (bad,good):
                    self.assertEqual(extract(result(value)),value)
                self.assertTrue(raw_issues(case,extract(result(bad))))
                self.assertFalse(raw_issues(case,extract(result(good))))

    def test_tool_boundary(self):
        self.assertEqual(tool()['toolChoice']['tool']['name'],NAME)
        for stop in ['max_tokens','end_turn','malformed_tool_use']:
            with self.assertRaises(ValueError):
                extract({**result(PRIVATE),'stopReason':stop})
        obj=result(PRIVATE)
        obj['output']['message']['content'][0]['toolUse']['input']['footer']='Your turn'
        with self.assertRaises(ValueError):
            extract(obj)
        self.assertEqual(extract(result(PRIVATE)),PRIVATE)
        self.assertTrue(raw_issues('challenge','Submit a review panel request within two days.'))

    def test_separate_context(self):
        message='What are my options?'
        for route in ('blocked','urgent','override'):
            self.assertEqual(json.loads(packet(message,route)),{'message':message})
            self.assertEqual(instruction(route),'')
        self.assertIn('public_reference', json.loads(packet(message,'panel')))
        self.assertIn('where to file', instruction('panel'))
        self.assertNotIn('host_context',json.loads(packet('Chat with me','blocked')))
        self.assertIn('host_context',json.loads(packet('Can I send chat to an app?', 'unknown')))
        self.assertNotEqual(json.loads(packet(message,'panel'))['public_reference'],
                            json.loads(packet(message,'form'))['public_reference'])
        self.assertIn('single continuous', instruction('unknown'))


if __name__=='__main__':
    unittest.main()
