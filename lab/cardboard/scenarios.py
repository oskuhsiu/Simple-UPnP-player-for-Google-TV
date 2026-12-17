import csv
import math
import sys


def rotation(axis, angle):
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    if axis == 'x':
        return [1, 0, 0, 0, c, -s, 0, s, c]
    if axis == 'y':
        return [c, 0, s, 0, 1, 0, -s, 0, c]
    return [c, -s, 0, s, c, 0, 0, 0, 1]


def product(a, b):
    return [sum(a[i * 3 + k] * b[k * 3 + j] for k in range(3)) for i in range(3) for j in range(3)]


class Trace:
    def __init__(self, mode):
        self.ms = 0
        self.mode = mode
        self.rows = []
        self.x = self.y = self.roll = 0
        self.tilt = 90
        self.h, self.v = {'standard': (12, 12), 'small': (6, 6), 'personal': (7, 11)}[mode]

    def move(self, duration, x=0, y=0, roll=0, tilt=90):
        for n in range(20, duration + 1, 20):
            self.ms += 20
            f = n / duration
            yaw = self.x + (x - self.x) * f
            pitch = self.y + (y - self.y) * f
            bank = self.roll + (roll - self.roll) * f
            world = rotation('x', self.tilt + (tilt - self.tilt) * f)
            m = product(product(product(world, rotation('y', -yaw)), rotation('x', pitch)), rotation('z', 90 + bank))
            self.rows.append([self.ms, 'pose', 1, *[round(v, 8) for v in m]])
        self.x, self.y, self.roll, self.tilt = x, y, roll, tilt

    def hold(self, duration):
        self.move(duration, self.x, self.y, self.roll, self.tilt)

    def stroke(self, direction, wait=0, half=160):
        x, y = {'U': (0, self.v), 'D': (0, -self.v), 'R': (self.h, 0), 'L': (-self.h, 0)}[direction]
        self.move(half, x, y, self.roll, self.tilt)
        self.hold(wait)
        self.move(half, 0, 0, self.roll, self.tilt)

    def pair(self, directions, wait=0):
        self.stroke(directions[0])
        self.hold(60)
        self.stroke(directions[1], wait)
        self.hold(80)

    def event(self, kind):
        self.rows.append([self.ms + 1, kind])

    def calibrate(self):
        self.hold(2020)
        for _ in range(3):
            self.move(240, .6, .8)
            self.move(260)
        for d in 'UUDDLLLRR':
            start = self.ms
            self.hold(600)
            if d == 'L' and self.ms < 18000:
                self.move(300, -.5)
                self.move(300)
            else:
                self.h, self.v = 8, 13
                half = 180 if d in 'LR' else 220
                self.stroke(d, half=half)
                self.hold(160 if d in 'LR' else 260)
                self.stroke(d, half=half)
            self.hold(3000 - self.ms + start)
        self.h, self.v = 7, 11

    def scenario(self, name):
        if self.mode == 'personal':
            self.calibrate()
        self.hold(2300)
        if name in ('standard', 'small', 'personal'):
            for pair in ('LL', 'RR', 'UD', 'DU', 'RL', 'UU', 'LR', 'UU', 'UU'):
                self.pair(pair)
            self.stroke('D')
            self.hold(600)
            self.pair('UR')
            self.hold(600)
            self.move(300, roll=60)
            self.hold(2600)
            self.move(600, tilt=180)
            self.hold(2400)
            self.pair('RR')
            self.pair('LL')
            self.pair('DD')
            self.hold(800)
            self.pair('DD')
        elif name == 'session':
            self.pair('UU')
            self.hold(1800)
            self.pair('UU')
            self.hold(1800)
            self.h, self.v = 5.6, 9.2
            self.pair('LL')
            self.pair('UU')
            self.h, self.v = 6, 9.6
            self.pair('LL')
            self.pair('UU')
            self.h, self.v = 7, 11
            for direction, interval in [('R', 300), ('U', 420), ('R', 340), ('U', 460)]:
                self.stroke(direction)
                self.hold(interval)
                self.stroke(direction)
                self.hold(700)
            self.move(600, tilt=180)
            self.hold(3000)
            self.pair('RR', 1400)
            for kind in ('gap', 'background', 'error'):
                direction = 'R' if kind == 'gap' else 'L'
                self.stroke(direction)
                self.move(160, self.h if direction == 'R' else -self.h, tilt=180)
                self.hold(1300)
                if kind != 'gap':
                    self.event(kind)
                if kind == 'error':
                    return
                self.ms += 700
                if kind == 'background':
                    self.event('resume')
                self.move(160, tilt=180)
                self.hold(2400)
                if kind == 'background':
                    self.pair('DD')
                    self.pair('DD')
        elif name == 'fixed':
            self.move(500, tilt=180)
            self.hold(3000)
            self.move(500, roll=90)
            self.hold(3200)
            self.move(500, roll=-90)
            self.hold(3000)
            self.move(500)
            self.hold(3000)
            self.pair('UU')
            self.hold(2000)
            self.pair('UU')
            self.hold(2000)
        elif name == 'held':
            for _ in range(6):
                self.pair('RR')
            self.pair('LL', 2260)
            self.hold(700)
            self.pair('RR', 2260)
            self.hold(700)
            self.pair('LL', 4600)
            self.pair('RR', 6000)
        elif name == 'gap':
            self.stroke('D')
            self.ms += 600
            self.stroke('D')
            self.hold(2400)
            self.stroke('D')
            self.hold(700)
            self.pair('DD')
            self.pair('DD')
            self.stroke('R')
            self.move(160, self.h)
            self.hold(1300)
            return
        elif name in ('error', 'exit', 'background'):
            self.stroke('R')
            self.move(160, self.h)
            self.hold(1300)
            self.event(name)
            if name != 'background':
                return
            self.ms += 700
            self.event('resume')
            self.move(160)
            self.hold(2300)
            self.pair('LL')
        elif name == 'live':
            self.pair('DD')
            self.pair('RR')
            self.pair('DD')
        elif name != 'quiet':
            raise ValueError(name)
        self.hold(600)
        self.event('exit')


def profile(name):
    if name in ('personal', 'session'):
        return 'personal'
    return 'small' if name == 'small' else 'standard'


if __name__ == '__main__':
    name = sys.argv[1]
    mode = sys.argv[2] if len(sys.argv) > 2 else profile(name)
    trace = Trace(mode)
    trace.scenario(name)
    csv.writer(sys.stdout, lineterminator='\n').writerows(trace.rows)
