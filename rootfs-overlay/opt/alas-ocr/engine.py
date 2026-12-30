# -*- coding: utf-8 -*-
"""Standalone PP-OCR (onnxruntime) engine, taken from ALAS-AOS's in-proc OCR overlay
(rootfs/overlays/module/ocr/rpc.py, AGPL-3.0) and kept outside the ALAS tree so the
upstream AzurLaneAutoScript sources stay byte-for-byte untouched."""
import logging
import os
import threading

logger = logging.getLogger("alas-ocr")

try:
    import numpy as np
except ImportError:  # pragma: no cover - rootfs 必然有 numpy，兜底只为明确报错语义
    np = None

try:
    import onnxruntime as ort
except ImportError:
    ort = None

try:
    import cv2
except ImportError:
    cv2 = None

try:
    from al_numpy import AlNumpyOcr
except Exception:  # al_numpy 自身依赖缺失/文件未铺时回落 PP-OCR，不拖死 rpc
    AlNumpyOcr = None

process = None  # 兼容原模块级变量（zerorpc 时代的服务进程句柄）

# DB 后处理阈值，与 PaddleOCR DBPostProcess 默认一致
_DET_THRESH = 0.3
_DET_BOX_THRESH = 0.6
_DET_UNCLIP_RATIO = 1.5
_DET_LIMIT_SIDE = 960
# rec 输入高（PP-OCR mobile rec 恒 48）
_REC_HEIGHT = 48


class _PpOcrEngine:
    """det+rec 两个 onnxruntime session 与 keys 表的载体。全部推理在本类内完成。"""

    def __init__(self, model_dir):
        if np is None or ort is None or cv2 is None:
            missing = [m for m, mod in [('numpy', np), ('onnxruntime', ort), ('cv2', cv2)] if mod is None]
            raise RuntimeError(f'AlasAos OCR: missing dependency: {", ".join(missing)}')

        det_path = os.path.join(model_dir, 'det.onnx')
        rec_path = os.path.join(model_dir, 'rec.onnx')
        keys_path = os.path.join(model_dir, 'keys.txt')
        for p in (det_path, rec_path, keys_path):
            if not os.path.isfile(p):
                raise RuntimeError(f'AlasAos OCR: model file not found: {p}')

        sess_options = ort.SessionOptions()
        sess_options.log_severity_level = 3
        threads = os.environ.get('ALASAOS_OCR_THREADS')
        if threads:
            sess_options.intra_op_num_threads = max(1, int(threads))
        providers = ['CPUExecutionProvider']
        self.det = ort.InferenceSession(det_path, sess_options=sess_options, providers=providers)
        self.rec = ort.InferenceSession(rec_path, sess_options=sess_options, providers=providers)
        self.det_in_name = self.det.get_inputs()[0].name
        self.det_out_name = self.det.get_outputs()[0].name
        self.rec_in_name = self.rec.get_inputs()[0].name
        self.rec_out_name = self.rec.get_outputs()[0].name

        # rec 输入 [batch, 3, 48, W]：W 为字符串/'?'/None 即动态宽，否则静态宽（320 需 padding）
        rec_shape = self.rec.get_inputs()[0].shape
        self.rec_height = rec_shape[2] if isinstance(rec_shape[2], int) else _REC_HEIGHT
        self.rec_width = rec_shape[3] if isinstance(rec_shape[3], int) else None

        with open(keys_path, encoding='utf-8') as f:
            self.keys = f.read().splitlines()

        # CTC blank 在 index 0（PaddleOCR 约定 'blank' 占位）。用输出维数对 keys 数反推映射：
        # out == keys+1 → index i>0 映射 keys[i-1]；out == keys+2 → 另有尾部 ' '（PaddleOCR 惯例追加）。
        rec_out_dim = self.rec.get_outputs()[0].shape[-1]
        n_keys = len(self.keys)
        if isinstance(rec_out_dim, int):
            if rec_out_dim == n_keys + 1:
                self._tail_char = None
            elif rec_out_dim == n_keys + 2:
                self._tail_char = ' '
            else:
                logger.warning(f'AlasAos OCR: rec output dim {rec_out_dim} != keys {n_keys} +1/+2, assume +1')
                self._tail_char = None
        else:
            self._tail_char = None

    # ---------------------------------------------------------------- rec（生产主路径）

    def rec_line(self, image):
        """单行图（ALAS extract_letters 产物，2D uint8 灰度或 3ch BGR/RGB）→ 识别字符串。"""
        image = self._to_3ch_uint8(image)
        h, w = image.shape[:2]
        img_h = self.rec_height
        # 高对齐 img_h、宽按比例；静态宽模型再 pad 到固定宽（对应 PaddleOCR resize_norm_img）
        resized_w = max(1, int(round(img_h * w / float(h))))
        if self.rec_width is not None:
            resized_w = min(resized_w, self.rec_width)
        resized = cv2.resize(image, (resized_w, img_h), interpolation=cv2.INTER_LINEAR)
        if self.rec_width is not None and resized_w < self.rec_width:
            pad = np.zeros((img_h, self.rec_width - resized_w, 3), dtype=np.uint8)
            resized = np.concatenate([resized, pad], axis=1)
        x = resized.astype(np.float32) / 255.0
        x = (x - 0.5) / 0.5
        x = x.transpose((2, 0, 1))[np.newaxis, ...]
        out = self.rec.run([self.rec_out_name], {self.rec_in_name: x})[0]
        return self._ctc_greedy(out[0])

    def _ctc_greedy(self, preds):
        """[T, C] logits → greedy decode：argmax + 去连续重复 + 去 blank(0)。"""
        idx = preds.argmax(axis=1)
        n_keys = len(self.keys)
        chars = []
        prev = -1
        for i in idx:
            i = int(i)
            if i != prev and i != 0:
                if 0 < i <= n_keys:
                    chars.append(self.keys[i - 1])
                elif self._tail_char is not None and i == n_keys + 1:
                    chars.append(self._tail_char)
            prev = i
        return ''.join(chars)

    # ---------------------------------------------------------------- det+rec（整屏全管线）

    def det_rec(self, image):
        """整图 → [每框识别串]。标准 PP-OCR 流程，后处理对应 PaddleOCR DBPostProcess。"""
        return [text for _, text in self.det_rec_debug(image)]

    def det_boxes_crops(self, image):
        """整图 → [(box, crop)]：det_rec_debug 的 det 半边，供 azur_lane numpy 引擎
        复用 PP-OCR 的检测、用自己的字体模型做识别（对应上游 cnocr ocr() 的
        line_split + ocr_for_single_lines 角色）。"""
        image = self._to_3ch_uint8(image)
        h, w = image.shape[:2]
        # det 输入：最长边限 960，高宽 32 对齐（对应 DetResizeForTest limit_type=max）
        ratio = min(1.0, _DET_LIMIT_SIDE / float(max(h, w)))
        rs_h = max(32, int(round(h * ratio / 32.0)) * 32)
        rs_w = max(32, int(round(w * ratio / 32.0)) * 32)
        x = cv2.resize(image, (rs_w, rs_h), interpolation=cv2.INTER_LINEAR).astype(np.float32) / 255.0
        x = (x - 0.5) / 0.5
        x = x.transpose((2, 0, 1))[np.newaxis, ...]
        pred = self.det.run([self.det_out_name], {self.det_in_name: x})[0][0, 0]  # [rs_h, rs_w]

        pairs = []
        for box in self._boxes_from_bitmap(pred, rs_h, rs_w, h, w):
            crop = self._get_rotate_crop_image(image, box)
            if crop is not None:
                pairs.append((box, crop))
        return pairs

    def det_rec_debug(self, image):
        """整图 → [(box[4x2], text)]。诊断/门禁脚本（spike-f-ocr-gate.py）用，生产走 det_rec。"""
        image = self._to_3ch_uint8(image)
        h, w = image.shape[:2]
        # det 输入：最长边限 960，高宽 32 对齐（对应 DetResizeForTest limit_type=max）
        ratio = min(1.0, _DET_LIMIT_SIDE / float(max(h, w)))
        rs_h = max(32, int(round(h * ratio / 32.0)) * 32)
        rs_w = max(32, int(round(w * ratio / 32.0)) * 32)
        x = cv2.resize(image, (rs_w, rs_h), interpolation=cv2.INTER_LINEAR).astype(np.float32) / 255.0
        x = (x - 0.5) / 0.5
        x = x.transpose((2, 0, 1))[np.newaxis, ...]
        pred = self.det.run([self.det_out_name], {self.det_in_name: x})[0][0, 0]  # [rs_h, rs_w]

        boxes = self._boxes_from_bitmap(pred, rs_h, rs_w, h, w)
        results = []
        for box in boxes:
            crop = self._get_rotate_crop_image(image, box)
            if crop is None:
                continue
            results.append((box, self.rec_line(crop)))
        return results

    def _boxes_from_bitmap(self, pred, rs_h, rs_w, src_h, src_w):
        """对应 PaddleOCR DBPostProcess.__call__ + boxes_from_bitmap（pyclipper unclip 用
        minAreaRect 等比外扩近似：文本框近矩形，扩距 d = area*unclip_ratio/perimeter 等价于
        每边外移 d，误差在 UI 文本场景可忽略）。"""
        bitmap = (pred > _DET_THRESH).astype(np.uint8)
        contours, _ = cv2.findContours(bitmap * 255, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
        boxes = []
        for contour in contours:
            # box 分数 = 框内 pred 均值（对应 get_box_score 的 box 裁剪近似，用 contour 掩膜）
            mask = np.zeros_like(bitmap)
            cv2.drawContours(mask, [contour], -1, 1, thickness=-1)
            score = float(pred[mask == 1].mean()) if mask.any() else 0.0
            if score < _DET_BOX_THRESH:
                continue
            # unclip：pyclipper 的多边形偏置，这里对 minAreaRect 的宽高各加 2d 近似
            rect = cv2.minAreaRect(contour)
            (cx, cy), (rw, rh), angle = rect
            area = max(cv2.contourArea(contour), 1.0)
            length = max(cv2.arcLength(contour, True), 1.0)
            distance = area * _DET_UNCLIP_RATIO / length
            rw += 2 * distance
            rh += 2 * distance
            if min(rw, rh) < 3:  # 对应 min_size=3
                continue
            box = cv2.boxPoints(((cx, cy), (rw, rh), angle))
            # 坐标映射回原图并裁剪边界
            box[:, 0] = np.clip(box[:, 0] * src_w / rs_w, 0, src_w - 1)
            box[:, 1] = np.clip(box[:, 1] * src_h / rs_h, 0, src_h - 1)
            boxes.append(box.astype(np.float32))
        # 与 PaddleOCR sorted_boxes 一致：按左上点 (y, x) 排序，阅读顺序自上而下
        boxes.sort(key=lambda b: (min(b[:, 1]), min(b[:, 0])))
        return boxes

    @staticmethod
    def _get_rotate_crop_image(image, points):
        """透视裁剪文本框，逐字对应 PaddleOCR get_rotate_crop_image。"""
        pts = points.astype(np.float32)
        width = int(max(np.linalg.norm(pts[0] - pts[1]), np.linalg.norm(pts[2] - pts[3])))
        height = int(max(np.linalg.norm(pts[0] - pts[3]), np.linalg.norm(pts[1] - pts[2])))
        if width <= 0 or height <= 0:
            return None
        pts_std = np.float32([[0, 0], [width, 0], [width, height], [0, height]])
        matrix = cv2.getPerspectiveTransform(pts, pts_std)
        dst = cv2.warpPerspective(image, matrix, (width, height),
                                  borderMode=cv2.BORDER_REPLICATE, flags=cv2.INTER_CUBIC)
        if dst.shape[0] / float(dst.shape[1]) >= 1.5:  # 竖排文本转正
            dst = np.rot90(dst)
        return dst

    @staticmethod
    def _to_3ch_uint8(image):
        image = np.asarray(image)
        if image.ndim == 2:
            # m0 硬坑：PP-OCR 对单通道输入静默返回空；ALAS pre_process 的 2D 灰度行图堆叠成 3ch
            image = np.stack([image] * 3, axis=-1)
        elif image.ndim == 3 and image.shape[2] == 4:
            image = image[..., :3]  # RGBA → 去 alpha
        if image.dtype != np.uint8:
            image = np.clip(image, 0, 255).astype(np.uint8)
        return np.ascontiguousarray(image)

    def close(self):
        self.det = None
        self.rec = None


