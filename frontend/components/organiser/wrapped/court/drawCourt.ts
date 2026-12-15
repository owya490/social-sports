import type { Scene } from "./chapters";

type Point = [number, number];
type Position = [number, number, number];
type Art = { player: HTMLImageElement; supporter: HTMLImageElement; event: HTMLImageElement };
const { sin, cos, PI, min, max, abs } = Math;
const scenes: Scene[] = ["cover", "serve", "tickets", "regulars", "players", "hours", "event", "events", "finish"];
const palettes = [
  ["#0a40c1", "#1458e8", "#104ed9", "#092c9e"],
  ["#103dba", "#2161ee", "#2055df", "#07298d"],
  ["#006650", "#009e77", "#00916b", "#004839"],
  ["#005b48", "#058a65", "#007858", "#004839"],
  ["#5821ae", "#8855f6", "#7742e4", "#3b1289"],
  ["#be3024", "#ff6741", "#f75537", "#98211c"],
  ["#92231a", "#d54026", "#ab2919", "#781b11"],
  ["#92231a", "#ff6741", "#d54026", "#781b11"],
  ["#103dba", "#2161ee", "#2055df", "#07298d"],
];
const lime = "#e8ff38",
  white = "#fffdf2",
  navy = "#091e4b";
const clamp = (x: number) => min(1, max(0, x)),
  ease = (x: number) => clamp(x) ** 2 * (3 - 2 * clamp(x)),
  mix = (a: number, b: number, t: number) => a + (b - a) * t;
function blend(a: string, b: string, t: number) {
  return (
    "rgb(" +
    [1, 3, 5]
      .map((k) => Math.round(mix(parseInt(a.slice(k, k + 2), 16), parseInt(b.slice(k, k + 2), 16), t)))
      .join(",") +
    ")"
  );
}
const stops: Position[] = [
  [0, 2, 0],
  [-8, 2.65, 1],
  [6, 0.95, -2],
  [2.3, 2.1, 1],
  [1.2, 3.4, -1.6],
  [-6, 0.1, 2.4],
];
// Each row sets rotation, tilt, screen centre (x, y), zoom, court target (x, z) and phone centre y.
const views = [
  [0.22, 0.89, 0.53, 0.56, 1.36, 0, 0, 0.55],
  [0.43, 0.72, 0.704, 0.52, 1.04, 0, 0, 0.674],
  [-0.8, 0.91, 0.277, 0.51, 1.19, 2.65, -0.5, 0.28],
  [-1.92, 0.96, 0.293, 0.707, 2.95, 6, -2, 0.412],
  [-3.04, 1.51, 0.688, 0.51, 1.03, 0, 0, 0.655],
  [-4.07, 0.39, 0.313, 0.643, 2.03, 1.2, -1.6, 0.442],
  [-5.48, 1.07, 0.69, 0.5, 1.79, -4, 1.5, 0.65],
  [-6.12, 0.94, 0.29, 0.52, 1.27, 0, 0, 0.27],
  [-6.65, 0.84, 0.69, 0.52, 0.95, 0, 0, 0.674],
];
const progress = [0, 1, 2, 2, 3, 4, 4.73, 4.88, 5];
function pose(q: number): Position {
  const n = min(4, Math.floor(q)),
    t = q - n;
  return stops[n].map(
    (v, j) => mix(v, stops[n + 1][j], t) + (j === 1 ? [1, 3.4, 2, 1.5, 0.25][n] * 4 * t * (1 - t) : 0)
  ) as Position;
}

export function drawCourt(
  c: CanvasRenderingContext2D,
  w: number,
  h: number,
  art: Art,
  year: number,
  previous: Scene,
  next: Scene,
  f: number
) {
  const mob = w / h < 0.95;
  const k = scenes.indexOf(previous),
    end = scenes.indexOf(next),
    t = ease(f);
  const appearance = (scene: Scene) => (previous === scene ? 1 - t : next === scene ? t : 0);
  const intro = appearance("cover");
  const { player, supporter, event: beach } = art;
  function dot([x, y]: Point, r: number, col: string) {
    c.fillStyle = col;
    c.beginPath();
    c.arc(x, y, r, 0, PI * 2);
    c.fill();
  }
  function line(a: Point, b: Point, col: string, size = 1) {
    c.beginPath();
    c.moveTo(...a);
    c.lineTo(...b);
    c.strokeStyle = col;
    c.lineWidth = size;
    c.stroke();
  }
  function poly(p: Point[], col: string) {
    c.beginPath();
    p.forEach((v) => c.lineTo(...v));
    c.closePath();
    c.fillStyle = col;
    c.fill();
  }
  function type(
    text: string,
    x: number,
    y: number,
    width: number,
    height: number,
    col: string,
    font = "Impact,Arial Black,sans-serif"
  ) {
    c.save();
    c.font = "200px " + font;
    c.fillStyle = col;
    c.translate(x, y);
    const size = c.measureText(text);
    c.scale(width / size.width, height / (size.actualBoundingBoxAscent + size.actualBoundingBoxDescent));
    c.fillText(text, 0, size.actualBoundingBoxAscent);
    c.restore();
  }
  function volleyball([x, y]: Point, r: number, theta: number) {
    c.save();
    c.translate(x, y);
    c.scale(r, r);
    dot([0, 0], 1, "#ffda19");
    c.clip();
    c.save();
    c.rotate(theta);
    for (let j = 0; j < 3; j++) {
      c.rotate((2 * PI) / 3);
      c.fillStyle = "#0642bf";
      c.fill(new Path2D("M0 0C.38 -.14 .65 -.54 .46 -1L.97 -.66C.92 -.05 .35 .35 -.28 .19Q-.1 .12 0 0"));
      c.strokeStyle = navy;
      c.lineWidth = 0.013;
      c.stroke(new Path2D("M0 0C.38 -.14 .65 -.54 .46 -1M-.28 .19C.35 .35 .92 -.05 .97 -.66M.23 .56Q1 .28 1.04 -.3"));
    }
    c.restore();
    const shade = c.createRadialGradient(-0.36, -0.44, 0, 0, 0, 1);
    shade.addColorStop(0, "#ffffff60");
    shade.addColorStop(0.55, "#ffffff00");
    shade.addColorStop(1, "#00154660");
    c.fillStyle = shade;
    c.fillRect(-1, -1, 2, 2);
    c.restore();
  }
  const [angle, tilt, X, Y, zoom, focusX, focusZ, phoneY] = views[k].map((v, j) => mix(v, views[end][j], t));
  const [bg, fill, alt, dark] = palettes[k].map((v, j) => blend(v, palettes[end][j], ease((f - 0.25) * 2)));
  c.fillStyle = bg;
  c.fillRect(0, 0, w, h);
  let unit = (mob ? min(w * 0.047, h * 0.022) : min(w * 0.029, h * 0.052)) * zoom;
  const cx = mob ? w * 0.5 : X * w,
    cy = mob ? h * phoneY : Y * h;
  const portrait = appearance("regulars"),
    photo = appearance("event");
  if (mob) unit *= 1 - 0.19 * portrait - 0.2 * appearance("hours");

  function project([x, y, z]: Position): Point {
    x -= focusX;
    z -= focusZ;
    const d = x * sin(angle) + z * cos(angle),
      scale = (unit * 34) / (34 - d * cos(tilt) - y * sin(tilt));
    return [cx + (x * cos(angle) - z * sin(angle)) * scale, cy + (d * sin(tilt) - y * cos(tilt)) * scale];
  }
  const P = (x: number, z: number, y = 0) => project([x, y, z]);
  const box = (x: number, z: number, u: number, v: number, y = 0): Point[] => [
    P(x, z, y),
    P(x, v, y),
    P(u, v, y),
    P(u, z, y),
  ];
  const lw = max(1.4, unit * 0.066);
  poly(box(-12, -7.5, 12, 7.5), alt);
  poly(box(-9, -4.5, 9, 4.5), fill);
  for (const x of [-9, -3, 0, 3, 9]) line(P(x, -4.5), P(x, 4.5), white, lw);
  for (const z of [-4.5, 4.5]) line(P(-9, z), P(9, z), white, lw);
  for (const x of [-3, 3])
    for (const side of [-1, 1])
      for (let i = 0; i < 5; i++) line(P(x, side * (4.7 + i * 0.33)), P(x, side * (4.85 + i * 0.33)), white, lw);
  poly([P(0, -5), P(2.7, -3.7), P(2.7, 6.3), P(0, 5)], "#08194e21");
  for (const z of [-5, 5]) line(P(0, z), P(2.7, z + 1.3), dark, lw * 2);
  function net() {
    for (let i = -40; i <= 40; i++) line(P(0, i / 8, 1.43), P(0, i / 8, 2.43), navy, 0.75);
    for (let i = 0; i <= 8; i++) line(P(0, -5, 1.43 + i / 8), P(0, 5, 1.43 + i / 8), navy, 0.8);
    for (const z of [-5, 5]) {
      line(P(0, z), P(0, z, 2.64), navy, lw * 3);
      line(P(0, z), P(0, z, 2.05), dark, lw * 5);
      line(P(0, z * 0.9, 2.43), P(0, z * 0.9, 3.24), white, lw * 0.7);
      for (let j = 0; j < 4; j++)
        line(P(0, z * 0.9, 2.43 + j * 0.2), P(0, z * 0.9, 2.53 + j * 0.2), "#ff4025", lw * 0.8);
    }
    line(P(0, -5, 2.43), P(0, 5, 2.43), white, lw * 1.75);
  }
  // Show each side's rotation and the path of the rally.
  const play = max(1, mix(progress[k], progress[end], f)),
    [bx, by, bz] = pose(play);
  if (intro < 1) {
    c.save();
    c.globalAlpha = 1 - intro;
    const teams = [
      [-8, 1],
      [-6, -2.6],
      [-4, 3],
      [-1.8, -3],
      [-2, 0.2],
      [-1, 2.8],
      [6, -2],
      [7, 1],
      [5, 3],
      [2.3, 1],
      [1.2, -1.6],
      [1.6, 3.3],
    ];
    teams.forEach(([x, z], i) => {
      const shift = min(1, abs(play - [1, 0, 0, 0, 0, 0, 2, 0, 0, 3, 4, 0][i]));
      const a = x + shift * 0.52 * sin(i + play * 2),
        b = z + shift * 0.4 * cos(i * 4 + play);
      const puck = (r: number, y: number, color: string) =>
        poly(
          Array.from({ length: 36 }, (_, j) => P(a + r * cos((j * PI) / 18), b + r * sin((j * PI) / 18), y)),
          color
        );
      puck(0.37, 0, dark);
      puck(0.31, 0.12, i < 6 ? white : navy);
      puck(0.18, 0.13, i < 6 ? dark : white);
    });
    c.restore();
  }
  net();
  if (intro < 1) {
    c.save();
    c.globalAlpha = 1 - intro;
    const tail = max(1, play - 1.25);
    for (let j = 0; j < 90; j++) {
      const tt = mix(tail, play, j / 90);
      if (j % 4 < 2 && play > 1) line(project(pose(tt)), project(pose(mix(tail, play, (j + 1) / 90))), lime, lw * 1.18);
    }
    if (play < 5) {
      c.globalAlpha *= 0.6;
      for (let j = 1; j < 36; j++) dot(project(pose(mix(play, min(5, play + 0.78), j / 36))), lw * 0.6, white);
    }
    const [sx, sy] = P(bx, bz);
    c.fillStyle = dark;
    c.beginPath();
    c.ellipse(sx, sy, unit * 0.47, unit * 0.47 * sin(tilt), angle * 0.13, 0, PI * 2);
    c.fill();
    line([sx, sy], project([bx, by, bz]), "#ffffff77", 1);
    c.restore();
  }
  if (intro > 0) cover(intro, 1 - intro);
  if (portrait) {
    c.save();
    c.globalAlpha = portrait;
    for (const r of [0.72, 1.02, 1.38]) {
      c.beginPath();
      for (let j = 0; j <= 90; j++) {
        const a = (j * PI) / 45;
        c.lineTo(...P(6 + cos(a) * r, -2 + sin(a) * r));
      }
      c.strokeStyle = r === 0.72 ? lime : "#ffffff77";
      c.lineWidth = r === 0.72 ? 4 : 1.3;
      c.stroke();
    }
    c.restore();
  }

  const b = project([bx, by, bz]),
    from = heroBall();
  c.save();
  c.globalAlpha = 1 - portrait;
  volleyball(
    [mix(from[0], b[0], 1 - intro), mix(from[1], b[1], 1 - intro) - sin(PI * (1 - intro)) * h * 0.085],
    mix(from[2], unit * 0.55, 1 - intro),
    (play - intro) * 8 - 0.8
  );
  c.restore();
  if (next === "finish") {
    const impact = ease((f - 0.45) / 0.55);
    c.save();
    c.globalAlpha = impact;
    for (let j = 0; j < 13; j++) {
      const a = (j * 2 * PI) / 13;
      const ray = (r: number) => P(-6 + r * cos(a), 2.4 + r * sin(a));
      line(ray(0.83 * impact), ray((j % 2 ? 1.15 : 1.6) * impact), lime, lw);
    }
    c.restore();
  }
  const sheet = portrait + appearance("events");
  if (sheet) {
    c.save();
    c.globalAlpha = sheet;
    c.fillStyle = "#fff";
    if (mob) c.fillRect(0, h * 0.498, w, h);
    else c.fillRect(w * 0.575, 0, w, h);
    c.restore();
  }
  if (portrait) profile(P(6, -2), portrait);
  if (photo && beach.complete && beach.naturalWidth) eventImage(P(-4, 1.5), photo);
  function badge(x: number, y: number, size: number, text: string, angle: number) {
    c.save();
    c.translate(x, y);
    c.rotate(angle);
    c.fillStyle = lime;
    c.fillRect(-size * 0.5, -size * 0.095, size, size * 0.19);
    c.font = "900 " + size * 0.086 + "px Arial";
    c.textAlign = "center";
    c.fillStyle = navy;
    c.fillText(text, 0, size * 0.032, size * 0.94);
    c.restore();
  }
  function profile([x, y]: Point, p: number) {
    c.save();
    c.globalAlpha = p;
    const r = (mob ? min(w * 0.269, h * 0.13) : min(h * 0.237, w * 0.153)) * (0.55 + 0.45 * p);
    const cy = y - r * 1.36;
    line([x, y], [x, cy], lime, 3);
    dot([x, y], r * 0.075, lime);
    dot([x, cy], r * 1.03, navy);
    dot([x, cy], r, lime);
    c.save();
    c.beginPath();
    c.arc(x, cy, r, 0, 2 * PI);
    c.clip();
    if (!supporter.complete || !supporter.naturalWidth) {
      c.restore();
      c.restore();
      return;
    }
    const wide = supporter.naturalWidth / supporter.naturalHeight;
    const aw = max(r * 2, r * 2.28 * wide);
    c.drawImage(supporter, x - aw / 2, cy - r, aw, aw / wide);
    c.restore();
    badge(x, cy + r * 0.88, r * 1.94, "TOP ATTENDEES", -0.065);
    c.restore();
  }
  function eventImage([x, y]: Point, p: number) {
    c.save();
    c.globalAlpha = p;
    c.translate(x, y);
    c.rotate(-0.082 + 0.21 * (1 - p));
    c.scale(0.6 + 0.4 * p, 0.6 + 0.4 * p);
    const a = mob ? min(w * 0.81, h * 0.5) : min(w * 0.434, h * 0.715),
      b = a * 0.686;
    c.fillStyle = navy;
    c.fillRect(-a * 0.49, -b * 0.49, a * 1.05, b * 1.08);
    c.fillStyle = white;
    c.fillRect(-a * 0.525, -b * 0.54, a * 1.05, b * 1.08);
    const ar = beach.naturalWidth / beach.naturalHeight;
    c.save();
    c.beginPath();
    c.rect(-a / 2, -b / 2, a, b);
    c.clip();
    const wide = max(a, b * ar);
    c.drawImage(beach, -wide / 2, -wide / ar / 2, wide, wide / ar);
    c.restore();
    badge(a * 0.236, b * 0.526, a * 0.56, "EVENT OF THE YEAR", 0.12);
    c.restore();
  }
  function athlete(): [number, number, number, number] {
    const height = mob ? min(h * 0.63, w * 1.36) : min(h * 0.86, w * 0.71);
    return [w * 0.515 - height / 3, h * (mob ? 0.905 : 0.985) - height, (height * 2) / 3, height];
  }
  function heroBall() {
    const [x, y, a, b] = athlete();
    return [x + a * 0.255, y + b * 0.006, b * 0.059];
  }
  function cover(op: number, q: number) {
    c.save();
    c.fillStyle = "rgba(10,64,193," + op * 0.62 + ")";
    c.fillRect(0, 0, w, h);
    c.globalAlpha = op;
    c.translate(0, -q * h * 0.08);
    type("WRAPPED", w * 0.04, h * (mob ? 0.133 : 0.13), w * 0.92, h * (mob ? 0.158 : 0.285), white);
    type(
      String(year),
      w * (mob ? 0.535 : 0.045),
      h * (mob ? 0.295 : 0.46),
      w * (mob ? 0.415 : 0.265),
      h * (mob ? 0.086 : 0.159),
      lime
    );
    if (mob) {
      c.fillStyle = white;
      c.font = min(w * 0.041, h * 0.026) + "px Georgia";
      c.textAlign = "center";
      c.fillText("The events you ran and who came back.", w / 2, h * 0.107, w * 0.9);
      c.textAlign = "left";
    } else {
      const x = w * 0.736,
        y = h * 0.51;
      c.fillStyle = white;
      c.font = "bold " + min(w * 0.011, h * 0.022) + "px Arial";
      c.fillText("ORGANISER RECAP / " + year, x, y);
      c.font = min(w * 0.0225, h * 0.042) + "px Georgia";
      ["The events you ran,", "who turned up and", "who came back."].forEach((a, j) =>
        c.fillText(a, x, y + h * (0.067 + j * 0.053))
      );
    }
    if (player.complete && player.naturalWidth) c.drawImage(player, ...athlete());
    c.restore();
  }
}
