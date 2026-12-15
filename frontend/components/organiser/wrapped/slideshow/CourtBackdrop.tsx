import { RefObject, useEffect, useRef } from "react";

type Point = [number, number];
type Position = [number, number, number];
type Context = CanvasRenderingContext2D;
const { sin, cos, PI, min, max } = Math;
const mix = (a: number, b: number, t: number) => a + (b - a) * t;
const clamp = (x: number) => max(0, min(1, x));
const ink = "#180f39";

// Coordinates in metres, with the net at x = 0. Each contact starts a new arc.
const contacts: Position[] = [
  [-8, 2.7, 1],
  [6, 1, -1],
  [2, 2.2, 1],
  [1, 3.15, -2],
  [-5, 1, 1],
  [-2, 2.2, -1],
  [-1, 3.25, 2],
  [5, 0.11, -2],
];

function ballAt(time: number): Position {
  const i = min(Math.floor(time), contacts.length - 2);
  const t = time - i;
  const [x, y, z] = contacts[i],
    [u, v, w] = contacts[i + 1];
  return [mix(x, u, t), mix(y, v, t) + 4 * t * (1 - t) * [3, 2, 1.5, 1.1, 2, 1.6, 0.4][i], mix(z, w, t)];
}

function ball(c: Context, [x, y]: Point, r: number, spin: number) {
  c.save();
  c.translate(x, y);
  c.scale(r, r);
  c.beginPath();
  c.arc(0, 0, 1, 0, 2 * PI);
  c.fillStyle = "#fff9df";
  c.shadowColor = "#ffae48";
  c.shadowBlur = min(60, r);
  c.fill();
  c.shadowBlur = 0;
  c.clip();
  c.save();
  c.rotate(spin);
  for (let i = 0; i < 3; i++) {
    c.rotate((2 * PI) / 3);
    c.fillStyle = "#ffd12d";
    c.beginPath();
    c.moveTo(0, 0);
    c.bezierCurveTo(0.24, -0.08, 0.67, -0.56, 0.5, -0.92);
    c.lineTo(1.1, -0.55);
    c.bezierCurveTo(0.94, -0.19, 0.42, 0.21, 0.08, 0.22);
    c.fill();
    c.fillStyle = "#194adc";
    c.beginPath();
    c.moveTo(0.08, 0.22);
    c.bezierCurveTo(0.42, 0.21, 0.94, -0.19, 1.1, -0.55);
    c.lineTo(1.12, -0.04);
    c.bezierCurveTo(0.92, 0.25, 0.52, 0.46, 0.24, 0.49);
    c.fill();
    c.beginPath();
    c.moveTo(0, 0);
    c.bezierCurveTo(0.24, -0.08, 0.67, -0.56, 0.5, -0.92);
    c.strokeStyle = "#281940";
    c.lineWidth = 0.017;
    c.stroke();
  }
  c.restore();
  const light = c.createRadialGradient(-0.34, -0.52, 0.04, 0, 0, 1);
  light.addColorStop(0, "#ffffff94");
  light.addColorStop(0.48, "#ffffff00");
  light.addColorStop(0.94, "#26044185");
  light.addColorStop(1, "#ffbc82");
  c.fillStyle = light;
  c.fillRect(-1, -1, 2, 2);
  c.restore();
}

function draw(c: Context, w: number, h: number, progress: number) {
  const phone = w < 768;
  const intro = 1 - clamp(progress * 13);
  const time = 7 * clamp((progress - 1 / 13) / (12 / 13));
  const [bx, by, bz] = ballAt(time);
  const angle = 0.64 * cos(time * 1.7 + 0.4);
  const tilt = 0.17 + 0.6 * sin(time * 1.22) ** 4;
  const cx = w * (phone ? 0.5 : 0.745),
    cy = h * (phone ? 0.74 : 0.58);
  const unit = min(w * (phone ? 0.061 : 0.036), h * (phone ? 0.052 : 0.085));
  const target = mix(bx * 0.72, 0, intro);
  const altitude = mix(by * 0.6 + 1, 1.8, intro);
  function project([x, y, z]: Position): Point {
    const depth = (x - target) * sin(angle) + z * cos(angle);
    const scale = (unit * 18) / (18 - depth * cos(tilt) - (y - altitude) * sin(tilt));
    return [
      cx + scale * ((x - target) * cos(angle) - z * sin(angle)),
      cy + scale * (depth * sin(tilt) - (y - altitude) * cos(tilt)),
    ];
  }
  function line(a: Point, b: Point, color: string, width: number) {
    c.beginPath();
    c.moveTo(...a);
    c.lineTo(...b);
    c.strokeStyle = color;
    c.lineWidth = width;
    c.stroke();
  }
  function dot([x, y]: Point, r: number, color: string) {
    c.fillStyle = color;
    c.beginPath();
    c.arc(x, y, r, 0, 2 * PI);
    c.fill();
  }
  const horizon = cy + unit * (0.1 - tilt * 6);
  const sky = c.createLinearGradient(0, 0, 0, horizon);
  ["#10092f", "#32166e", "#a43391", "#ff5869", "#ffad55"].forEach((color, i) =>
    sky.addColorStop([0, 0.43, 0.73, 0.9, 1][i], color)
  );
  c.fillStyle = sky;
  c.fillRect(0, 0, w, h);
  for (let i = 0; i < 170; i++) {
    const x = (w * ((i * 0.618) % 1) + w + angle * 100) % w;
    const y = (((i * i * 97) % 997) / 997) * horizon;
    dot([x, y], i % 9 === 0 ? 1.6 : 0.7, "#fff8");
  }
  const sunX = cx + unit * (angle * 4 - 3);
  const radius = unit * 4.3;
  c.save();
  c.shadowColor = "#ff7646";
  c.shadowBlur = 70;
  dot([sunX, horizon - radius * 0.45], radius, "#ffe384");
  c.restore();
  for (let i = 0; i < 8; i++) {
    const y = horizon - radius * (1 - i * 0.13);
    const dx = Math.sqrt(radius ** 2 - (y - horizon + radius * 0.45) ** 2);
    line([sunX - dx, y], [sunX + dx, y], "#ff8063", radius * (0.01 + i * 0.009));
  }
  const sea = c.createLinearGradient(0, horizon, 0, h);
  sea.addColorStop(0, "#fb5274");
  sea.addColorStop(0.22, "#662488");
  sea.addColorStop(1, ink);
  c.fillStyle = sea;
  c.fillRect(0, horizon, w, h - horizon);
  for (let i = 0; i < 90; i++) {
    const x = sunX + radius * sin(i * 43) * 0.8,
      y = horizon + i * unit * 0.018;
    line([x, y], [x + unit * cos(i) * 2, y], "#ffdf8955", 1.3);
  }
  // Distant skyline and illuminated windows.
  for (let i = -4; i < w / 16 + 6; i++) {
    const x = i * 16 + angle * 55,
      height = unit * (0.4 + sin(i * 15) ** 6 * 1.7);
    c.fillStyle = "#421651";
    c.fillRect(x, horizon - height, 17, height);
    for (let j = 6; j < height; j += 8)
      if (sin(i * j) > 0) {
        c.fillStyle = "#ffb164";
        c.fillRect(x + 4, horizon - j, 6, 2);
      }
  }
  const ground = (x: number, z: number) => project([x, 0, z]);
  const corners = [ground(-8, -4), ground(8, -4), ground(8, 4), ground(-8, 4)];
  c.beginPath();
  corners.forEach((p) => c.lineTo(...p));
  c.closePath();
  c.fillStyle = "#342175";
  c.fill();
  c.strokeStyle = "#ffcf93";
  c.lineWidth = 3;
  c.stroke();
  for (let i = -7; i <= 7; i++) line(ground(i, -4), ground(i, 4), "#fb94ff42", 1);
  for (let i = -3; i <= 3; i++) line(ground(-8, i), ground(8, i), "#fb94ff42", 1);
  c.lineCap = "round";
  for (let i = 0; i <= 8; i++) {
    const y = 1.43 + i / 8;
    line(project([0, y, -4]), project([0, y, 4]), i === 8 ? "#fff8db" : ink, i === 8 ? 3 : 1);
  }
  for (let i = -32; i <= 32; i++) line(project([0, 1.43, i / 8]), project([0, 2.43, i / 8]), ink, 0.8);
  for (const z of [-4, 4]) line(ground(0, z), project([0, 2.8, z]), "#ffe461", unit * 0.11);

  // The server moves in to receive the return at contact four.
  contacts.slice(0, -1).forEach(([startX, startY, z], i) => {
    if (i === 4) return;
    const returning = i === 0 && time >= 2;
    const x = i === 0 ? mix(startX, contacts[4][0], clamp(time / 3)) : startX;
    const y = returning ? contacts[4][1] : startY;
    const reach = max(0, 1 - Math.abs(time - (returning ? 4 : i)) * 3) * (1 - intro);
    const stride = sin(time * 5 + i) * (1 - reach);
    const shift = (bx - x) * 0.08 * (1 - reach);
    const jump = max(0, y - 2.2) * reach;
    const side = -Math.sign(x);
    const player = (offset: number, height: number): Point =>
      project([x + shift + side * (offset - 0.32), height + jump, z + stride * 0.5]);
    const hip = player(0, 0.84),
      shoulder = player(0.06, 1.4);
    const shirt = x < 0 ? "#ffb62e" : "#40faff";
    const [footX, footY] = player(0, -jump);
    c.fillStyle = "#10052880";
    c.beginPath();
    c.ellipse(footX, footY, unit * 0.65, unit * 0.12, 0, 0, 2 * PI);
    c.fill();
    for (const sign of [-1, 1]) {
      const knee = player(0.23 * sign + 0.1, 0.47);
      line(hip, knee, ink, unit * 0.2);
      const foot = player((0.37 + stride * 0.09) * sign, 0.06);
      line(knee, foot, ink, unit * 0.14);
      line(foot, [foot[0] + side * unit * 0.13, foot[1]], "#fff1e1", unit * 0.09);
      const elbow = player(0.33 * sign + 0.14, mix(1.12, y - jump - 0.24, reach));
      line(shoulder, elbow, ink, unit * 0.115);
      line(elbow, player(mix(0.36 * sign + 0.32, 0.32, reach), mix(1.27, y - jump, reach)), ink, unit * 0.105);
    }
    line(hip, shoulder, shirt, unit * 0.39);
    line(hip, player(0, 0.72), ink, unit * 0.39);
    dot(player(0.1, 1.76), unit * 0.185, ink);
    if (i % 2) dot(player(-0.09, 1.83), unit * 0.1, ink);
    line(player(-0.06, 1.8), player(0.24, 1.84), shirt, unit * 0.05);
    c.font = "bold " + unit * 0.24 + "px monospace";
    c.fillStyle = ink;
    c.textAlign = "center";
    c.fillText(String(i + 1), ...player(0.04, 1.19));
  });
  const focus = project([bx, by, bz]);
  const center: Point = [
    mix(focus[0], cx, intro),
    mix(focus[1], cy - unit * (phone ? (h < 680 ? 1.8 : 3.5) : 2.9), intro),
  ];
  for (let i = 26; time > 0 && i > 0; i--) {
    const p = project(ballAt(max(0, time - i * 0.009)));
    dot(p, unit * 0.21 * (1 - i / 27), "#fff69555");
  }
  ball(c, center, unit * (0.27 + intro * 2.55 + 0.35 * sin(PI * time) ** 6), time * 6 + progress * 12);
  if (!phone) {
    const shade = c.createLinearGradient(0, 0, w * 0.65, 0);
    shade.addColorStop(0, "#10082ff5");
    shade.addColorStop(0.59, "#10082f99");
    shade.addColorStop(1, "#10082f00");
    c.fillStyle = shade;
    c.fillRect(0, 0, w, h);
  }
}

export function CourtBackdrop({
  story,
  reduced,
  onIndex,
}: {
  story: RefObject<HTMLElement | null>;
  reduced: boolean;
  onIndex: (index: number) => void;
}) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const el = canvas.current,
      root = story.current;
    const c = el?.getContext("2d");
    if (!el || !root || !c) return;
    const sections = Array.from(root.querySelectorAll("section"));
    let frame = 0;
    let previousProgress = -1;
    const schedule = () => {
      if (frame) return;
      frame = requestAnimationFrame(() => {
        frame = 0;
        const w = el.clientWidth,
          h = el.clientHeight;
        const ratio = min(devicePixelRatio, 2);
        const resized = el.width !== Math.round(w * ratio) || el.height !== Math.round(h * ratio);
        if (resized) {
          el.width = Math.round(w * ratio);
          el.height = Math.round(h * ratio);
        }
        c.setTransform(ratio, 0, 0, ratio, 0, 0);
        const top = root.getBoundingClientRect().top;
        const progress = clamp(-top / max(1, root.offsetHeight - h));
        const next = sections.findIndex((s) => s.getBoundingClientRect().bottom > h * 0.45);
        onIndex(next < 0 ? sections.length - 1 : next);
        const position = reduced ? 0 : progress;
        if (resized || previousProgress !== position) draw(c, w, h, position);
        previousProgress = position;
      });
    };
    const observer = new ResizeObserver(schedule);
    observer.observe(root);
    observer.observe(el);
    window.addEventListener("scroll", schedule, { passive: true });
    schedule();
    return () => {
      cancelAnimationFrame(frame);
      observer.disconnect();
      window.removeEventListener("scroll", schedule);
    };
  }, [story, reduced, onIndex]);
  return <canvas ref={canvas} aria-hidden className="absolute inset-0 h-full w-full" />;
}
