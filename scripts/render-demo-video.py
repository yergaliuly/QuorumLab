#!/usr/bin/env python3
"""Render a labelled data-driven walkthrough of an ACTUAL successful demo run.

No screenshot, browser automation, generated benchmark or simulated live data.
Needs Pillow, DejaVu fonts and ffmpeg. Output is a new directory with PNGs/MP4/manifest.
"""
import argparse
import hashlib
import json
import subprocess
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

W, H = 1600, 900
INK, NAVY, TEAL, MUTED = '#183247', '#204c72', '#086f77', '#526a7c'
FONT = Path('/usr/share/fonts/truetype/dejavu')


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def font(size, bold=False):
    return ImageFont.truetype(str(FONT / ('DejaVuSans-Bold.ttf' if bold else 'DejaVuSans.ttf')), size)


def wrap(draw, text, xy, width, size=23, fill=INK, bold=False, max_lines=5):
    x, y = xy
    words = str(text).split()
    lines, line = [], ''
    for word in words:
        candidate = (line + ' ' + word).strip()
        if draw.textlength(candidate, font=font(size, bold)) > width and line:
            lines.append(line)
            line = word
        else:
            line = candidate
    if line:
        lines.append(line)
    if len(lines) > max_lines:
        lines = lines[:max_lines]
        lines[-1] += '…'
    for line in lines:
        draw.text((x, y), line, fill=fill, font=font(size, bold))
        y += size * 1.45
    return y


def base(index, total, source):
    image = Image.new('RGB', (W, H), '#f4f7fa')
    draw = ImageDraw.Draw(image)
    draw.rectangle((0, 0, W, 105), fill=NAVY)
    draw.text((48, 25), 'QuorumLab', font=font(35, True), fill='white')
    draw.text((355, 38), 'Реальное выполнение / сохранённые свидетельства', font=font(22), fill='#d9eaf5')
    draw.text((48, 115), 'Визуализация raw данных. Это не запись браузера.', font=font(18), fill=MUTED)
    draw.line((48, 840, 1552, 840), fill='#c5d6e1', width=2)
    draw.text((48, 857), source[:112], font=font(15), fill=MUTED)
    draw.text((1440, 854), f'{index}/{total}', font=font(20), fill=NAVY)
    return image, draw


def nodes(draw, items):
    for i, node in enumerate(items):
        x = 48 + i * 510
        online, status = node.get('online', False), node.get('status', {})
        role = status.get('role', 'Недоступен') if online else 'Недоступен'
        draw.rounded_rectangle((x, 295, x + 484, 595), radius=12, fill='white', outline='#c5d6e1', width=2)
        draw.rectangle((x + 12, 296, x + 472, 302), fill=TEAL if role == 'LEADER' else '#9cb0bf')
        draw.text((x + 24, 322), node['id'], font=font(31, True), fill=INK)
        draw.text((x + 135, 331), role, font=font(21, True), fill=TEAL if role == 'LEADER' else MUTED)
        if online:
            for j, (label, key) in enumerate([('Term', 'term'), ('Log', 'lastLogIndex'), ('Commit', 'commitIndex'), ('Applied', 'lastApplied')]):
                draw.text((x + 24 + j * 112, 393), label, font=font(18), fill=MUTED)
                draw.text((x + 24 + j * 112, 427), str(status.get(key, '—')), font=font(30, True), fill=INK)
            last, boundary = status.get('lastLogIndex', 0), status.get('snapshotIndex', 0)
            for j, entry in enumerate(range(max(boundary + 1, last - 11), last + 1)):
                color = TEAL if entry <= status.get('lastApplied', 0) else '#d8ab65' if entry <= status.get('commitIndex', 0) else '#cbdbe8'
                draw.rounded_rectangle((x + 24 + j * 36, 492, x + 57 + j * 36, 527), radius=3, fill=color)
                draw.text((x + 27 + j * 36, 498), str(entry), font=font(14), fill='white' if color == TEAL else INK)
            draw.text((x + 24, 551), f'Snapshot boundary: {boundary}', font=font(17), fill=MUTED)
        else:
            wrap(draw, 'Процесс недоступен. Предыдущее состояние не показывается как текущее.', (x + 24, 408), 426, 23)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('run', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    result = json.loads((args.run / 'demo-result.json').read_text())
    if result.get('outcome') != 'PASS':
        raise SystemExit('Refusing to render an incomplete/failed run as a successful walkthrough')
    steps = [json.loads(line) for line in (args.run / 'steps.jsonl').read_text().splitlines()]
    assert len(steps) >= 15 and all(item['step']['passed'] for item in steps)
    manifest = json.loads((args.run / 'manifest.json').read_text())
    args.output.mkdir(parents=True, exist_ok=False)
    source = f"Run SHA256 {sha(args.run / 'steps.jsonl')[:20]} | source {manifest['source'][:45]}"
    total = len(steps) + 2
    image, draw = base(1, total, source)
    wrap(draw, 'Что сохраняется, когда лидер исчезает?', (48, 195), 1450, 43, bold=True)
    wrap(draw, '3 JVM · собственный Raft · WAL · quorum 2/3', (48, 305), 1450, 31)
    wrap(draw, 'PUT/GET → kill лидера → election → partition → heal → exact replay → Porcupine → restart всех узлов.', (48, 400), 1350, 31)
    wrap(draw, 'Все переходы ниже записаны при выполнении scripts/test-showcase.sh. Роли — sampled observations, не атомарный снимок кластера.', (48, 635), 1450, 24, MUTED)
    image.save(args.output / 'frame-000.png')
    for i, item in enumerate(steps, 1):
        image, draw = base(i + 1, total, source)
        step, state = item['step'], item['state']
        wrap(draw, step['title'], (48, 172), 1470, 33, bold=True, max_lines=2)
        draw.text((48, 260), f"Step {i}/{len(steps)} · {item['at']} · assertion PASS", font=font(19), fill=TEAL)
        nodes(draw, state.get('nodes', []))
        wrap(draw, step['detail'], (48, 620), 1470, 21, max_lines=4)
        history = state.get('history', [])
        unknown = sum(op.get('result') is None for op in history)
        verdict = state.get('checker', {}).get('verdict', 'NOT_RUN')
        replay = state.get('replay', {}).get('detail', 'NOT_RUN')
        draw.text((48, 790), f"History: {len(history)} calls / {unknown} unknown     Checker: {verdict}     Replay: {replay}", font=font(21, True), fill=NAVY)
        image.save(args.output / f'frame-{i:03d}.png')
    image, draw = base(total, total, source)
    wrap(draw, 'Сценарий выполнен. Границы остаются явными.', (48, 185), 1450, 40, bold=True)
    final = result['state']
    wrap(draw, f"GET account/A = {final['lastValue']} после recovery. Porcupine: {final['checker']['verdict']}. Replay: {final['replay']['detail']}.", (48, 295), 1430, 29)
    evidence = json.loads((args.run / 'archived-evidence.json').read_text())
    target = next(cell for cell in evidence['benchmarks']['results'] if cell['config']['concurrency'] == 32 and cell['config']['valueBytes'] == 1024 and cell['config']['readPercent'] == 0 and not cell['config']['leaderFailure'])
    values = target['throughputAndLatency']
    wrap(draw, f"Архив M8: 72 workload cells. Target32/1KiB: {values['writesPerSecond']} writes/s, p95 {values['p95Nanos']/1e6:.0f} ms. Ориентиры 100/s и200ms не достигнуты.", (48, 420), 1430, 28)
    wrap(draw, 'Это process crash/recovery и проверка конкретных histories. Не проверка физического отключения питания, не математическое доказательство и не замена приёмке человеком.', (48, 610), 1430, 25, MUTED)
    image.save(args.output / f'frame-{len(steps)+1:03d}.png')
    frames = sorted(args.output.glob('frame-*.png'))
    concat = args.output / 'frames.txt'
    concat.write_text(''.join(f"file '{file.name}'\nduration 8\n" for file in frames) + f"file '{frames[-1].name}'\n")
    subprocess.run(['ffmpeg', '-hide_banner', '-loglevel', 'error', '-n', '-f', 'concat', '-safe', '1', '-i', str(concat),
                    '-vf', 'fps=24', '-c:v', 'libx264', '-preset', 'medium', '-crf', '22', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', str(args.output / 'quorumlab-demo.mp4')], check=True)
    inputs = ['manifest.json', 'steps.jsonl', 'demo-result.json', 'history.json', 'checker.json', 'replays.json', 'archived-evidence.json']
    provenance = {'kind': 'Data-driven visualization of an actual successful run; not a browser screen recording',
                  'inputSha256': {name: sha(args.run / name) for name in inputs}, 'frames': len(frames),
                  'videoSha256': sha(args.output / 'quorumlab-demo.mp4'), 'scriptSha256': sha(Path(__file__))}
    (args.output / 'video-manifest.json').write_text(json.dumps(provenance, indent=2) + '\n')
    print(json.dumps(provenance, indent=2))


if __name__ == '__main__':
    main()
