# -*- coding: utf-8 -*-
"""OCR server for AzurLaneAutoScript (zerorpc protocol, same as ALAS's own module/ocr/rpc.py).

ALAS runs with Ocr.UseOcrServer: true and Ocr.OcrClientAddress pointing here, so the
upstream ALAS tree is used byte-for-byte unmodified. The OCR engine (PP-OCR onnxruntime
models and the numpy port of the azur_lane font model) lives outside the ALAS tree, in
this directory (taken from ALAS-AOS, AGPL-3.0).
"""
import argparse
import os
import pickle
import sys
import threading

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import zerorpc

from engine import _PpOcrEngine

try:
    from al_numpy import AlNumpyOcr
except Exception:  # pragma: no cover
    AlNumpyOcr = None


class OCRServer:
    """Implements the same methods as ALAS's own OCRServer (zerorpc)."""

    def __init__(self, model_dir):
        self.model_dir = model_dir
        self.lock = threading.RLock()
        self._pp = None
        self._pp_failed = False
        self._al = None
        self._al_failed = False
        self._cand = {}

    # ---- engines (lazy, like module/ocr/models.py OcrModel) ----

    def _pp_engine(self):
        with self.lock:
            if self._pp is None and not self._pp_failed:
                try:
                    self._pp = _PpOcrEngine(self.model_dir)
                    print("[alas-ocr] PP-OCR engine loaded", flush=True)
                except Exception as e:
                    self._pp_failed = True
                    print("[alas-ocr] PP-OCR load failed: %r" % (e,), flush=True)
            return self._pp

    def _al_engine(self):
        if AlNumpyOcr is None:
            return None
        with self.lock:
            if self._al is None and not self._al_failed:
                try:
                    self._al = AlNumpyOcr(os.path.join(self.model_dir, "azur_lane"))
                    print("[alas-ocr] azur_lane numpy model loaded", flush=True)
                except Exception as e:
                    self._al_failed = True
                    print("[alas-ocr] azur_lane model load failed: %r" % (e,), flush=True)
            return self._al

    # ---- helpers ----

    def _cand_for(self, lang):
        return self._cand.get(lang)

    def _best_text(self, lang, image):
        cand = self._cand_for(lang)
        al = self._al_engine() if lang == "azur_lane" else None
        if al is not None:
            with self.lock:
                return "".join(al.ocr_for_single_line(image, cand))
        eng = self._pp_engine()
        if eng is None:
            return ""
        with self.lock:
            return eng.rec_line(image)

    def _best_texts(self, lang, images):
        cand = self._cand_for(lang)
        al = self._al_engine() if lang == "azur_lane" else None
        if al is not None:
            with self.lock:
                return ["".join(r) for r in al.ocr_for_single_lines(images, cand)]
        eng = self._pp_engine()
        if eng is None:
            return ["" for _ in images]
        with self.lock:
            return [eng.rec_line(img) for img in images]

    def _all_texts(self, lang, image):
        cand = self._cand_for(lang)
        eng = self._pp_engine()
        if eng is None:
            return []
        al = self._al_engine() if lang == "azur_lane" else None
        if al is not None:
            with self.lock:
                pairs = eng.det_boxes_crops(image)
                if not pairs:
                    return []
                return ["".join(r) for r in al.ocr_for_single_lines([c for _, c in pairs], cand)]
        with self.lock:
            return eng.det_rec(image)

    # ---- zerorpc surface (same signatures as ALAS's own server) ----

    def hello(self):
        return "hello"

    def ocr(self, lang, img_fp):
        img = pickle.loads(img_fp)
        return [list(line) for line in self._all_texts(lang, img)]

    def ocr_for_single_line(self, lang, img_fp):
        img = pickle.loads(img_fp)
        return list(self._best_text(lang, img))

    def ocr_for_single_lines(self, lang, img_list):
        imgs = [pickle.loads(x) for x in img_list]
        return [list(s) for s in self._best_texts(lang, imgs)]

    def set_cand_alphabet(self, lang, cand_alphabet):
        self._cand[lang] = cand_alphabet
        return None

    def atomic_ocr(self, lang, img_fp, cand_alphabet):
        self._cand[lang] = cand_alphabet
        return self.ocr(lang, img_fp)

    def atomic_ocr_for_single_line(self, lang, img_fp, cand_alphabet):
        self._cand[lang] = cand_alphabet
        return self.ocr_for_single_line(lang, img_fp)

    def atomic_ocr_for_single_lines(self, lang, img_list, cand_alphabet):
        self._cand[lang] = cand_alphabet
        return self.ocr_for_single_lines(lang, img_list)

    def debug(self, lang, img_list):
        return None

    def ping(self):
        return "pong"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=22268)
    ap.add_argument("--model-dir", default=os.path.join(HERE, "models"))
    args = ap.parse_args()
    srv = OCRServer(args.model_dir)
    # warm the engines up so the first ALAS call is not slow
    threading.Thread(target=lambda: (srv._pp_engine(), srv._al_engine()), daemon=True).start()
    server = zerorpc.Server(srv, heartbeat=None)
    server.bind("tcp://127.0.0.1:%d" % args.port)
    print("[alas-ocr] listening on 127.0.0.1:%d, models=%s" % (args.port, args.model_dir), flush=True)
    server.run()


if __name__ == "__main__":
    main()
