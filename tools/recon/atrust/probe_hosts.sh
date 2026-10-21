#!/usr/bin/env bash
for h in ehall.sdju.edu.cn card.sdju.edu.cn zhhq.sdju.edu.cn epay.sdju.edu.cn my.sdju.edu.cn xjwgl.sdju.edu.cn mportal.sdju.edu.cn jwgl.sdju.edu.cn; do
  out=$(curl -sS -k -o /dev/null -D - --max-time 15 "https://$h/" 2>/dev/null | tr -d '\r' | grep -iE '^(HTTP/|location:|server:)' | head -4 | tr '\n' ' | ')
  echo "$h => $out"
done
