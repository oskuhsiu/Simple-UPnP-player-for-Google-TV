import csv
import io
import subprocess
import sys
import time
from pathlib import Path

from scenarios import Trace, profile

PACKAGE = 'dev.upnp.lab'
OUTPUT = Path(__file__).parent / 'build' / 'trials'
ALL = ['quiet', 'live', 'fixed', 'standard', 'small', 'personal', 'held', 'gap', 'background', 'error', 'exit', 'session']


def adb(*args, data=None):
    return subprocess.run(['adb', *args], input=data, check=True, capture_output=True, text=True).stdout


def execute(name, mode, contents, duration):
    trial = name + str(time.time_ns())
    folder = OUTPUT / trial
    folder.mkdir(parents=True)
    print(trial, mode, flush=True)
    adb('shell', '-T', f"run-as {PACKAGE} sh -c 'cat > files/{trial}.csv'", data=contents)
    adb('shell', 'am', 'start', '-W', '-f', '0x10008000', '-n', PACKAGE + '/.LabActivity',
        '--es', 'trial', trial, '--es', 'trace', trial, '--es', 'mode', mode,
        '--el', 'position', '0' if name == 'held' else '60000',
        '--ez', 'paused', 'false' if name == 'live' else 'true')
    time.sleep(5 + duration / 1000 + .6)
    if name == 'gap':
        adb('shell', 'input', 'keyevent', 'BACK')
    for _ in range(30):
        events = adb('exec-out', 'run-as', PACKAGE, 'cat', f'files/{trial}/events.csv')
        if ',decoder,' in events or ',failure' in events:
            break
        time.sleep(.25)
    else:
        raise RuntimeError(events)
    samples = adb('exec-out', 'run-as', PACKAGE, 'cat', f'files/{trial}/input.csv')
    (folder / 'input.csv').write_text(samples)
    (folder / 'events.csv').write_text(events)
    if name in ('error', 'session'):
        adb('shell', 'input', 'keyevent', 'BACK')
    return list(csv.reader(events.splitlines())), samples


def verify(name, rows):
    def matching(action):
        return [r for r in rows if r[5] == action]

    gestures = [r[6] for r in matching('gesture')]
    seeks = [(int(r[1]), int(r[2])) for r in matching('seek')]
    toggles = [r[3] for r in matching('toggle')]
    print(gestures, seeks, toggles, flush=True)
    if name not in ('error', 'session'):
        assert matching('decoder')[0][6] == '1'
    if name in ('standard', 'small', 'personal'):
        assert gestures == ['LEFT', 'RIGHT', 'VERTICAL', 'VERTICAL', 'HORIZONTAL', 'UP', 'HORIZONTAL',
                            'UP', 'UP', 'RIGHT', 'LEFT', 'DOWN', 'DOWN']
        assert seeks == [(60000, 45000), (45000, 60000), (60000, 75000), (75000, 60000)]
        assert toggles == ['true', 'false']
        assert [r[4] for r in matching('panel')] == ['true', 'true', 'false']
        assert len(matching('cancel')) == 1
    elif name == 'session':
        assert gestures == ['UP', 'UP', 'LEFT', 'UP', 'RIGHT', 'UP', 'HOLD_RIGHT', 'STOP',
                            'HOLD_RIGHT', 'HOLD_LEFT', 'DOWN', 'DOWN', 'HOLD_LEFT']
        assert [b for a, b in seeks[:-3]] == [45000, 60000, 75000, 90000, 105000,
                                              120000, 135000, 150000, 135000, 120000, 105000]
        assert [b - a for a, b in seeks[-3:]] == [-15000] * 3
        assert toggles == ['true', 'false']
        assert len(matching('stop')) == 4
        assert [r[5] for r in rows if r[5] in ('gap', 'background', 'resume', 'error', 'failure')] == [
            'gap', 'background', 'resume', 'error', 'failure']
    elif name == 'held':
        assert gestures == ['RIGHT'] * 6 + ['HOLD_LEFT', 'STOP', 'HOLD_RIGHT', 'STOP'] * 2
        assert [b for a, b in seeks[:-1]] == [15000 * i for i in
                [1, 2, 3, 4, 5, 6, 5, 4, 3, 2, 1, 0, 1, 2, 3, 4, 5, 6, 5, 4, 3, 2, 1, 0, *range(1, 12)]]
        assert seeks[-1][0] == 165000 and seeks[-1][1] in (179999, 180000)
        assert len(matching('stop')) == 4
    elif name in ('gap', 'error', 'background', 'exit'):
        assert len(matching('stop')) == 1
        assert matching(name)
        assert [b - a for a, b in seeks] == [15000] * 3 + ([-15000] if name == 'background' else [])
        if name == 'error':
            assert matching('failure') and not matching('gap')
        if name == 'gap':
            assert toggles == ['true', 'false'] and len(matching('gap')) == 2
        if name == 'background':
            assert matching('resume')[0][3] == 'false'
    elif name == 'live':
        assert gestures == ['DOWN', 'RIGHT', 'DOWN'] and toggles == ['false', 'true']
        assert len(seeks) == 1 and seeks[0][1] - seeks[0][0] == 15000
    else:
        assert gestures == (['UP', 'UP'] if name == 'fixed' else [])
        assert not seeks and not toggles
    if rows[0][6] == 'personal':
        assert [r[6] for r in matching('retry')] == ['←']
        assert [r[6] for r in matching('direction')] == list('↑↑↓↓←←→→')
        assert len(matching('settings')) == 1


def check(name):
    mode = profile(name)
    trace = Trace(mode)
    trace.scenario(name)
    buffer = io.StringIO()
    csv.writer(buffer, lineterminator='\n').writerows(trace.rows)
    rows, samples = execute(name, mode, buffer.getvalue(), trace.ms)
    verify(name, rows)
    if mode == 'personal':
        assert ',demo,' in samples and ',pose,' in samples
        repeated, replay = execute(name, mode, samples, trace.ms)
        def matrices(data):
            return [r for r in data.splitlines() if ',pose,' in r or ',demo,' in r]
        assert matrices(samples) == matrices(replay)
        verify(name, repeated)
        def behavior(events):
            return [(r[0], int(r[2]) - int(r[1]), r[3:]) for r in events
                    if r[5] in ('gesture', 'seek', 'toggle', 'panel', 'cancel', 'settings', 'stop', 'gap', 'error', 'background', 'resume')]
        assert behavior(rows) == behavior(repeated)
    print(name, 'passed', flush=True)


if __name__ == '__main__':
    for scenario in sys.argv[1:] or ALL:
        check(scenario)
