"""Generate FTP manager app icon: a blue folder with a transfer arrow, SaltUI-style."""
from PIL import Image, ImageDraw
import os

OUT_DIR = r"C:\应用\工具\ftpServer\ftp-kotlin\icons"
os.makedirs(OUT_DIR, exist_ok=True)

S = 512
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

BLUE = (47, 107, 255, 255)       # 主色，和 UI 的 highlight 一致
BLUE_DARK = (36, 87, 218, 255)
WHITE = (255, 255, 255, 255)
LIGHT = (232, 240, 255, 255)

# 圆角底板
d.rounded_rectangle([24, 24, S - 24, S - 24], radius=96, fill=BLUE)

# 文件夹主体（浅色）
d.rounded_rectangle([96, 176, 416, 384], radius=28, fill=WHITE)
# 文件夹顶部标签
d.rounded_rectangle([96, 150, 250, 210], radius=18, fill=WHITE)
d.rectangle([96, 190, 416, 228], fill=WHITE)

# 传输双箭头（蓝色，画在文件夹上）
arrow_y = 280
# 向右箭头
d.line([168, arrow_y, 288, arrow_y], fill=BLUE, width=22)
d.polygon([(288, arrow_y - 30), (338, arrow_y), (288, arrow_y + 30)], fill=BLUE)
# 向左箭头
arrow_y2 = 336
d.line([344, arrow_y2, 224, arrow_y2], fill=BLUE_DARK, width=22)
d.polygon([(224, arrow_y2 - 30), (174, arrow_y2), (224, arrow_y2 + 30)], fill=BLUE_DARK)

# PNG（窗口图标用，多尺寸）
png_path = os.path.join(OUT_DIR, "app-icon.png")
img.save(png_path)

# ICO（exe 图标用，多尺寸）
ico_path = os.path.join(OUT_DIR, "app-icon.ico")
img.save(ico_path, format="ICO", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])

print("PNG", png_path, os.path.getsize(png_path))
print("ICO", ico_path, os.path.getsize(ico_path))
