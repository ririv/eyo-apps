import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from build import Notices, merge_web_notices


class NoticeGroupingTest(unittest.TestCase):
    def test_merge_web_and_native_without_losing_attribution(self):
        notices = Notices()
        notices.add('native', ['共同许可', '版权甲\n另一份许可'])
        with TemporaryDirectory() as temp:
            web = Path(temp) / 'dist'
            web.mkdir()
            web.with_suffix('.licenses.json').write_text(json.dumps({
                'version': 1,
                'groups': [
                    {'names': ['web'], 'text': '共同许可'},
                    {'names': ['web'], 'text': '版权乙\n另一份许可'},
                ],
            }), encoding='utf-8')
            merge_web_notices(notices, web)
        output = notices.format()
        self.assertIn('native\nweb\n' + '=' * 40 + '\n\n共同许可', output)
        self.assertEqual(output.count('共同许可'), 1)
        self.assertIn('版权甲\n另一份许可', output)
        self.assertIn('版权乙\n另一份许可', output)
