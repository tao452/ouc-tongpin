"""Generate the project's native line icons (no external assets)."""
import json
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2] / "apps/miniprogram"
ASSETS = ROOT / "assets/tabs"
ASSETS.mkdir(parents=True, exist_ok=True)
names = ["home", "search", "publish", "message", "mine"]
for name in names:
    for selected, color in [(False, "#8296a2"), (True, "#27b584")]:
        image = Image.new("RGBA", (96, 96))
        draw = ImageDraw.Draw(image)
        def line(points):
            draw.line(points, fill=color, width=6, joint="curve")
        if name == "home":
            line([(12, 43), (48, 13), (84, 43)])
            line([(23, 37), (23, 80), (40, 80), (40, 59), (56, 59), (56, 80), (73, 80), (73, 37)])
        elif name == "search":
            draw.ellipse((17, 12, 70, 65), outline=color, width=6)
            line([(61, 59), (83, 81)])
        elif name == "publish":
            draw.ellipse((12, 12, 84, 84), outline=color, width=6)
            line([(48, 28), (48, 68)])
            line([(28, 48), (68, 48)])
        elif name == "message":
            draw.rounded_rectangle((12, 15, 84, 70), radius=20, outline=color, width=6)
            line([(29, 68), (24, 83), (48, 70)])
            for x in (31, 48, 65):
                draw.ellipse((x-3, 39, x+3, 45), fill=color)
        else:
            draw.ellipse((32, 12, 64, 44), outline=color, width=6)
            draw.arc((18, 51, 78, 104), 180, 360, fill=color, width=6)
            line([(18, 78), (78, 78)])
        image.resize((48, 48), Image.Resampling.LANCZOS).save(ASSETS / (name + ("-active" if selected else "") + ".png"))
config = json.loads((ROOT / "app.json").read_text(encoding="utf-8"))
for tab, name in zip(config["tabBar"]["list"], names):
    tab["iconPath"] = "assets/tabs/" + name + ".png"
    tab["selectedIconPath"] = "assets/tabs/" + name + "-active.png"
(ROOT / "app.json").write_text(json.dumps(config, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("Generated 10 tab icons")
