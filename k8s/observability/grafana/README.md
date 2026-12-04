# Grafana

Provision datasources (Prometheus/Mimir, Loki, Tempo) and dashboards from
the `dashboards/` folder. Configure correlations:

- logs <-> traces (trace_id derived field + "Logs for this span")
- metrics -> traces (exemplars)
