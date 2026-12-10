FROM python:3.12-slim AS proto
RUN pip install --no-cache-dir grpcio-tools==1.71.0
WORKDIR /build
COPY proto/transfer.proto .
RUN python -m grpc_tools.protoc -I. --python_out=. transfer.proto

FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY wallet/ wallet/
COPY --from=proto /build/transfer_pb2.py wallet/
COPY checks/ checks/
USER nobody
CMD ["uvicorn","wallet.api:app","--host","0.0.0.0","--port","8000"]
