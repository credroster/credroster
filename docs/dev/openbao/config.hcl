# Local development OpenBao that keeps its data between restarts (see start.sh). OpenBao's built-in raft storage, as a
# single node.
storage "raft" {
  path    = "/openbao/file"
  node_id = "dev"
}

listener "tcp" {
  address     = "0.0.0.0:8200"
  tls_disable = true
}

api_addr     = "http://127.0.0.1:8200"
cluster_addr = "http://127.0.0.1:8201"
ui           = true
